FROM node:26.14.0-bookworm-slim
WORKDIR /app
COPY backend ./backend
COPY admin-web ./admin-web
COPY release/version.json ./release/version.json
RUN mkdir /data && chown node:node /data
USER node
ENV JELLYCAST_DATA_DIRECTORY=/data JELLYCAST_BIND_ADDRESS=0.0.0.0 JELLYCAST_API_PORT=38471
EXPOSE 38471
CMD ["node", "backend/start.mjs"]

