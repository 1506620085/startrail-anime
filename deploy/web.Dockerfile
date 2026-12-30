FROM node:24-bookworm-slim AS build
WORKDIR /build
COPY web/package*.json ./
RUN npm ci --no-fund --no-audit
COPY web/ .
RUN npm run typecheck && npm run build

FROM nginx:1.28-alpine
COPY deploy/nginx.conf /etc/nginx/nginx.conf
COPY --from=build /build/dist /srv/site
USER 101:101
EXPOSE 8080
ENTRYPOINT ["nginx","-g","daemon off;"]
