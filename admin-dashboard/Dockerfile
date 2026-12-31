# syntax=docker/dockerfile:1
# BahariMRV admin console (React + Vite) — Fly.io production image
#
# Same shape as web/Dockerfile and the same build-context caveat recorded there:
# the repository commits one root lockfile for all npm workspaces, so this
# directory-local context installs from admin-dashboard/package.json with
# `npm install`, matching executor/Dockerfile.
#
# This console calls the admin surface (/api/v1/admin/*), which the API gates on
# the admin role. Hosting it as its own origin costs nothing extra at the
# backend: auth is a bearer token and httpx.CORS already takes an explicit
# origin allowlist.

# ── Build stage ───────────────────────────────────────────────────────────────
FROM node:22-alpine AS builder

WORKDIR /app

COPY package.json ./
RUN npm install --no-audit --no-fund

# Inlined at build time by Vite. admin-dashboard/src/lib/api.ts reads only
# VITE_API_URL and appends /api/v1 itself.
ARG VITE_API_URL=""
ENV VITE_API_URL=$VITE_API_URL

COPY tsconfig.json vite.config.ts index.html ./
COPY src ./src
RUN npm run build

# ── Run stage ─────────────────────────────────────────────────────────────────
FROM nginx:1.27-alpine

COPY nginx.conf /etc/nginx/conf.d/default.conf
COPY --from=builder /app/dist /usr/share/nginx/html

EXPOSE 8080

HEALTHCHECK --interval=30s --timeout=5s --start-period=10s --retries=3 \
  CMD wget -qO- http://localhost:8080/healthz || exit 1

CMD ["nginx", "-g", "daemon off;"]
