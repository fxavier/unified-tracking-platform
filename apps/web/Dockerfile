FROM node:24-alpine AS build
WORKDIR /app
COPY package.json package-lock.json ./
RUN npm ci
COPY . .
RUN npm run build

FROM caddy:2.11.9-alpine
COPY Caddyfile /etc/caddy/Caddyfile
COPY --from=build /app/dist /srv
# The base image can be older than the fixes of its packages.
RUN apk upgrade --no-cache && adduser -D utp && chown -R utp /data /config
USER utp
