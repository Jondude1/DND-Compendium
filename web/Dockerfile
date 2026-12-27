# The relay only. The website itself is static and deploys to GitHub Pages.
FROM node:22-alpine AS build
WORKDIR /app
COPY package.json package-lock.json ./
RUN npm ci --ignore-scripts
COPY tsconfig.json tsconfig.server.json ./
COPY src/shared src/shared
COPY src/server src/server
RUN npx tsc -p tsconfig.server.json

FROM node:22-alpine
ENV NODE_ENV=production PORT=8080
WORKDIR /app
COPY package.json package-lock.json ./
RUN npm ci --omit=dev --ignore-scripts && npm cache clean --force
COPY --from=build /app/dist/server ./dist/server
ARG BUILD_VERSION=dev
ENV BUILD_VERSION=$BUILD_VERSION
USER node
EXPOSE 8080
HEALTHCHECK --interval=30s --timeout=3s CMD wget -qO- http://127.0.0.1:8080/healthz || exit 1
CMD ["node", "dist/server/server/main.js"]
