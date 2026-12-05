# Build from repository root so shared /backend/src modules resolve cleanly:
#   docker build -f bridge/Dockerfile -t sakhisafe-bridge .

FROM node:22-alpine AS base

WORKDIR /app

# Copy shared backend modules used by the bridge (openrouter, jsonParser, sanitizer, orderReconciler)
COPY backend/ ./backend/

# Install bridge production dependencies first for Docker layer caching
COPY bridge/package*.json ./bridge/
RUN npm --prefix /app/bridge install --omit=dev && npm cache clean --force

# Copy bridge source
COPY bridge/ ./bridge/

WORKDIR /app/bridge
RUN chown -R node:node /app
USER node

ENV NODE_ENV=production
ENV PORT=3000
ENV HOST=0.0.0.0

EXPOSE 3000

CMD ["node", "src/index.js"]
