ARG BUILD_MODE=source
FROM node:22-alpine AS source
WORKDIR /src
COPY package*.json ./
RUN --mount=type=cache,target=/root/.npm npm ci --no-audit --no-fund
COPY index.html vite.config.js jsconfig.json ./
COPY public/ public/
COPY src/ src/
RUN npm run build

FROM scratch AS local
COPY dist/ /src/dist/

FROM ${BUILD_MODE} AS artifact

FROM nginx:1.28-alpine
COPY nginx.conf /etc/nginx/conf.d/default.conf
COPY --from=artifact /src/dist/ /usr/share/nginx/html/
HEALTHCHECK --interval=20s --timeout=5s --retries=5 CMD wget -qO /dev/null http://127.0.0.1:8080/ || exit 1
