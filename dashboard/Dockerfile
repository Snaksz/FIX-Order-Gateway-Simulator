FROM node:20-alpine
WORKDIR /app
COPY package.json ./
RUN npm install
COPY . .
EXPOSE 5173
# dev server is fine for a demo/portfolio; use `npm run build && npm run preview` for prod
CMD ["npm", "run", "dev"]
