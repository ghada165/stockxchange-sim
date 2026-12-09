# Image du front Next.js en deux etapes: construction, puis execution.
#   docker compose --profile app up -d --build

# --- 1. Construction ---
FROM node:22-slim AS build
WORKDIR /app
COPY package.json package-lock.json ./
RUN npm ci
COPY . .
# Adresse du backend vue par le NAVIGATEUR (pas par le conteneur): figee dans le code au build
ARG NEXT_PUBLIC_API_BASE_URL=http://localhost:8080
ENV NEXT_PUBLIC_API_BASE_URL=$NEXT_PUBLIC_API_BASE_URL
RUN npm run build

# --- 2. Execution ---
FROM node:22-slim
WORKDIR /app
ENV NODE_ENV=production
COPY --from=build /app ./
# Utilisateur sans privileges fourni par l'image node
USER node
EXPOSE 3000
CMD ["npm", "start"]
