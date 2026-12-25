FROM node:22-alpine AS build
WORKDIR /src
COPY package.json package-lock.json ./
RUN npm ci
COPY . .
RUN npm run build

FROM nginxinc/nginx-unprivileged:alpine
ENV PORT=8080
ENV BACKEND_URL=http://backend:8080
ENV NGINX_ENVSUBST_FILTER=^(PORT|BACKEND_URL)$
COPY nginx.conf.template /etc/nginx/templates/default.conf.template
COPY --from=build /src/dist /usr/share/nginx/html
