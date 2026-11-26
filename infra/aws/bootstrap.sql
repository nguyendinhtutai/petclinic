\getenv customers_pw CUSTOMERS_DB_PASSWORD
\getenv billing_pw BILLING_DB_PASSWORD

SELECT format('CREATE ROLE %I LOGIN', role_name)
FROM (VALUES ('petclinic_customers'), ('petclinic_billing')) AS roles(role_name)
WHERE NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = role_name)
\gexec

ALTER ROLE petclinic_customers PASSWORD :'customers_pw';
ALTER ROLE petclinic_billing PASSWORD :'billing_pw';
GRANT petclinic_customers, petclinic_billing TO petclinicadmin WITH SET TRUE;

SELECT format('CREATE DATABASE %I OWNER %I', db_name, role_name)
FROM (VALUES ('customers', 'petclinic_customers'), ('billing', 'petclinic_billing')) AS databases(db_name, role_name)
WHERE NOT EXISTS (SELECT 1 FROM pg_database WHERE datname = db_name)
\gexec

REVOKE CONNECT ON DATABASE customers, billing FROM PUBLIC;
