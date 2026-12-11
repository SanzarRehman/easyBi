# syntax=docker/dockerfile:1.7
# EasyBI web image: the Angular build served by nginx, which also proxies /api, sign-in and /auth (Keycloak).
# Build context: ../frontend. The nginx config is mounted from deploy/nginx.conf.
FROM node:24-alpine AS build
WORKDIR /src
ENV PUPPETEER_SKIP_DOWNLOAD=1 PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD=1 NG_CLI_ANALYTICS=false CI=1
COPY package.json package-lock.json ./
RUN --mount=type=cache,target=/root/.npm npm ci --no-audit --no-fund
COPY . .
RUN npx ng build --configuration production

FROM nginx:1.29-alpine
COPY --from=build /src/dist/frontend/browser /usr/share/nginx/html
EXPOSE 8080
