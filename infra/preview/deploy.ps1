param(
    [Parameter(Mandatory)][ValidateSet('aws', 'gcp')][string]$Cloud,
    [Parameter(Mandatory)][string]$Kubeconfig,
    [Parameter(Mandatory)][string]$Context
)

$ErrorActionPreference = 'Stop'
$ns = 'petclinic-preview'
$revision = '99ad0c50eb85'
$isAws = $Cloud -eq 'aws'
$port = if ($isAws) { 18092 } else { 18093 }
$expectedContext = if ($isAws) { 'petclinic-aws-sydney' } else { 'gke_petclinic-multicloud_asia-southeast1_petclinic-gke' }
if ($Context -ne $expectedContext) { throw "Expected context $expectedContext." }
$kube = @('--kubeconfig', $Kubeconfig, '--context', $Context)
$local = Join-Path $PSScriptRoot '../../tools/local'

function K { kubectl.exe @kube @args }
function Apply($obj) {
 Write-Output "Applying $($obj.kind)/$($obj.metadata.name)"
 $source = [IO.Path]::GetTempFileName()
 try {
  [IO.File]::WriteAllText($source, ($obj | ConvertTo-Json -Depth 45 -Compress))
  K apply --server-side --field-manager=petclinic-preview --request-timeout=30s -f $source
  if ($LASTEXITCODE -ne 0) { throw "Failed to apply $($obj.kind)/$($obj.metadata.name)." }
 } finally {
  Remove-Item -LiteralPath $source -Force
 }
}
$services=[ordered]@{gateway=8080;customers=8081;visits=8082;vets=8083;appointments=8084;billing=8085}
$images=@{}
foreach($service in $services.Keys) {
 $tag="${service}-$revision"
 if ($isAws) {
  $repo='588081155987.dkr.ecr.ap-southeast-2.amazonaws.com/petclinic/preview'
  $digest=aws.exe ecr describe-images --repository-name petclinic/preview --image-ids "imageTag=$tag" --query 'imageDetails[0].imageDigest' --output text
 } else {
  $repo="asia-southeast1-docker.pkg.dev/petclinic-multicloud/petclinic/preview-$service"
  $digest=gcloud.cmd artifacts docker images describe "${repo}:$tag" --project petclinic-multicloud '--format=value(image_summary.digest)' --quiet
 }
 if ($LASTEXITCODE -ne 0 -or $digest -notmatch '^sha256:[a-f0-9]{64}$') { throw "No verified image for $service on $cloud." }
 $images[$service]="$repo@$digest"
}
function Token {
 $bytes=New-Object byte[] 32
 $rng=[Security.Cryptography.RandomNumberGenerator]::Create()
 try { $rng.GetBytes($bytes); return [BitConverter]::ToString($bytes).Replace('-','').ToLowerInvariant() } finally { $rng.Dispose() }
}
$found=K get namespace $ns --ignore-not-found -o json
if($LASTEXITCODE -ne 0){throw 'Cannot check namespace.'}
if($found -and (($found | ConvertFrom-Json).metadata.labels.'app.kubernetes.io/part-of' -ne 'petclinic-preview')) {throw 'Namespace already exists with unrelated ownership.'}
Apply @{apiVersion='v1';kind='Namespace';metadata=@{name=$ns;labels=@{'app.kubernetes.io/part-of'='petclinic-preview'}}}
$exists=K -n $ns get secret preview-secrets -o name --ignore-not-found
if($LASTEXITCODE -ne 0){throw 'Cannot inspect preview credentials.'}
if(!$exists) {
 Apply @{apiVersion='v1';kind='Secret';metadata=@{name='preview-secrets';namespace=$ns};type='Opaque';stringData=@{API_KEY=(Token);DB_PASSWORD=(Token)}}
}
$seed = K -n $ns get configmap postgres-init --ignore-not-found -o name --request-timeout=15s
if ($LASTEXITCODE -ne 0) { throw 'Cannot inspect the database seed.' }
if (!$seed) {
 $seedPath = Join-Path $local 'init-db.sql'
 K -n $ns create configmap postgres-init "--from-file=01-init-db.sql=$seedPath" --request-timeout=20s
 if ($LASTEXITCODE -ne 0) { throw 'Cannot create the database seed.' }
}
Apply @{apiVersion='networking.k8s.io/v1';kind='NetworkPolicy';metadata=@{name='namespace-ingress-only';namespace=$ns};spec=@{podSelector=@{};policyTypes=@('Ingress');ingress=@(@{from=@(@{podSelector=@{}})})}}
function Ref($name,$key) { @{name=$name;valueFrom=@{secretKeyRef=@{name='preview-secrets';key=$key}}} }
function Vars($settings) {
 @($settings.GetEnumerator() | ForEach-Object { @{name=$_.Key;value=[string]$_.Value} })
}
function Service($name,$portNum) {
 @{apiVersion='v1';kind='Service';metadata=@{name=$name;namespace=$ns};spec=@{type='ClusterIP';selector=@{app=$name};ports=@(@{name='http';port=$portNum;targetPort=$portNum})}}
}
function Deploy($name,$container,$volumes=@()) {
 @{apiVersion='apps/v1';kind='Deployment';metadata=@{name=$name;namespace=$ns};spec=@{replicas=1;strategy=@{type='Recreate'};selector=@{matchLabels=@{app=$name}};template=@{metadata=@{labels=@{app=$name}};spec=@{automountServiceAccountToken=$false;containers=@($container);volumes=$volumes}}}}
}
$db=@{name='postgres';image='postgres:16';ports=@(@{containerPort=5432});env=@((Vars @{POSTGRES_DB='postgres';POSTGRES_USER='petclinic'})) + @((Ref 'POSTGRES_PASSWORD' 'DB_PASSWORD'));volumeMounts=@(@{name='data';mountPath='/var/lib/postgresql/data'},@{name='init';mountPath='/docker-entrypoint-initdb.d';readOnly=$true});resources=@{requests=@{cpu='100m';memory=if($isAws){'128Mi'}else{'512Mi'}};limits=@{memory=if($isAws){'256Mi'}else{'512Mi'}}};readinessProbe=@{exec=@{command=@('pg_isready','-h','127.0.0.1','-U','petclinic')};periodSeconds=3}}
Apply (Service 'postgres' 5432)
Apply (Deploy 'postgres' $db @(@{name='data';emptyDir=@{}},@{name='init';configMap=@{name='postgres-init'}}))
K -n $ns rollout status deployment/postgres --timeout=150s
if($LASTEXITCODE -ne 0){throw 'Private preview database did not start.'}
$sample=@{}
Get-Content -LiteralPath (Join-Path $local '.env.example') | ForEach-Object {
 if($_ -match '^(CLINIC_(LOGIN|CUSTOMER)_[A-Z_]+)=(.*)$'){ $sample[$Matches[1]]=$Matches[3] }
}
$links=@{gateway=@('customers','visits','vets','appointments','billing');visits=@('customers');appointments=@('customers','vets');billing=@('customers','visits')}
foreach($service in $services.Keys) {
 $portNum=$services[$service]
 $settings=@{SERVER_PORT=$portNum;TZ='Asia/Ho_Chi_Minh';JAVA_TOOL_OPTIONS='-Xms32m -Xmx152m -XX:+UseSerialGC -XX:ActiveProcessorCount=2'}
 $refs=@((Ref 'API_KEY' 'API_KEY'))
 if($service -eq 'gateway') {
  foreach($key in $sample.Keys){ $settings[$key]=$sample[$key] }
  $settings.CLINIC_SESSION_SECURE='false'
  $settings.SMTP_HOST='localhost'
  $settings.CLINIC_PUBLIC_BASE_URL="http://localhost:$port"
 } else {
  $settings.DB_HOST='postgres';$settings.DB_PORT='5432';$settings.DB_USER='petclinic';$settings.DB_NAME=$service;$settings.DB_SSLMODE='disable'
  $refs+=Ref 'DB_PASSWORD' 'DB_PASSWORD'
  if($service -eq 'customers'){$settings.PUBLIC_DOMAIN="localhost:$port"}
 }
 foreach($peer in $links[$service]) { $settings[$peer.ToUpperInvariant()+'_URL']="http://${peer}:$($services[$peer])" }
 $health=@{httpGet=@{path='/actuator/health';port=$portNum};periodSeconds=4;timeoutSeconds=3}
 $startup=$health.Clone()
 $startup.failureThreshold=if($isAws){60}else{150}
 $app=@{name=$service;image=$images[$service];ports=@(@{containerPort=$portNum});env=@((Vars $settings))+$refs;resources=@{requests=@{cpu='100m';memory=if($isAws){'220Mi'}else{'512Mi'}};limits=@{memory=if($isAws){'320Mi'}else{'512Mi'}}};startupProbe=$startup;readinessProbe=$health}
 Apply (Service $service $portNum)
 Apply (Deploy $service $app)
}
foreach($service in $services.Keys) {
 K -n $ns rollout status "deployment/$service" --timeout=660s
 if($LASTEXITCODE -ne 0){K -n $ns get pods;throw "Private $service did not become ready on $cloud."}
}
K -n $ns get services -o 'custom-columns=NAME:.metadata.name,TYPE:.spec.type'
if($LASTEXITCODE -ne 0){exit $LASTEXITCODE}
Write-Output "Private PetClinic ready on $cloud, revision $revision."
