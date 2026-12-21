FROM rabbitmq:4.1-management@sha256:8544248931ca3c51b79ca06378b4124b567541e700f69ee257f649d53d42eb9b
RUN apt-get update && apt-get upgrade --yes && rm -rf /var/lib/apt/lists/*
