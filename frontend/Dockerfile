# syntax=docker/dockerfile:1

FROM node:24-alpine AS build
WORKDIR /src
COPY package.json package-lock.json ./
RUN npm ci
COPY . .
RUN npx ng build

# Unprivileged nginx: listens on 8080, runs as uid 101.
FROM nginxinc/nginx-unprivileged:stable-alpine
# Where /api is forwarded. Override in Kubernetes if the backend Service has another name.
ENV BACKEND_URL=http://backend:8080
COPY nginx.conf.template /etc/nginx/templates/default.conf.template
COPY --from=build /src/dist/frontend/browser /usr/share/nginx/html
EXPOSE 8080
