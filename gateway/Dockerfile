FROM node:24-alpine
WORKDIR /app
COPY server.ts ./
ENV LISTEN_HOST=0.0.0.0 SESSION_DIR=/app/data
RUN mkdir /app/data && chown node:node /app/data
USER node
EXPOSE 3080
CMD ["node", "server.ts"]
