FROM node:22-alpine
RUN apk add --no-cache docker-cli
WORKDIR /app
COPY server.js ./server.js
ENV NODE_ENV=production
EXPOSE 8788
CMD ["node", "server.js"]
