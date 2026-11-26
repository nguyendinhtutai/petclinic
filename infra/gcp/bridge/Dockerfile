FROM nginxinc/nginx-unprivileged:stable-alpine
ENV NGINX_ENVSUBST_FILTER="^(VETS_UPSTREAM|VISITS_UPSTREAM|APPOINTMENTS_UPSTREAM)$"
COPY default.conf.template /etc/nginx/templates/default.conf.template
