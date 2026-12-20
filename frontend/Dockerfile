# syntax=docker/dockerfile:1
FROM node:25-alpine@sha256:bdf2cca6fe3dabd014ea60163eca3f0f7015fbd5c7ee1b0e9ccb4ced6eb02ef4 AS build
WORKDIR /build
COPY package.json package-lock.json ./
RUN --mount=type=cache,target=/root/.npm npm ci --no-audit --no-fund
COPY . .
ARG VITE_HEALTHBRIDGE_TWO_SERVICE=0
ENV VITE_HEALTHBRIDGE_TWO_SERVICE=$VITE_HEALTHBRIDGE_TWO_SERVICE
RUN npm run build

FROM nginxinc/nginx-unprivileged:stable-alpine@sha256:f5116ed4606f3eb015dd4a8e28cb9b351476dc0ad4bc6e9f93b19cec130cdf03
USER root
RUN cp /etc/nginx/nginx.conf /tmp/unprivileged-nginx.conf \
    && apk del nginx-module-geoip nginx-module-image-filter nginx-module-njs nginx-module-xslt \
    && apk add --no-cache 'nginx>=1.30.9-r0' \
    && apk upgrade --no-cache \
    && mv /tmp/unprivileged-nginx.conf /etc/nginx/nginx.conf
COPY nginx.conf /etc/nginx/conf.d/default.conf
COPY --from=build /build/dist /usr/share/nginx/html
USER 101
RUN nginx -t
EXPOSE 8080
HEALTHCHECK --interval=15s --timeout=4s --start-period=10s --retries=4 \
  CMD wget -q -O /dev/null http://127.0.0.1:8080/readyz || exit 1
