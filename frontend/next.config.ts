import type { NextConfig } from "next";

const API_URL = process.env.API_URL ?? "http://localhost:8090";

const nextConfig: NextConfig = {
  /* config options here */
  cacheComponents: true,
  partialPrefetching: true,
  turbopack: {
    rules: {
      "*.css": {
        loaders: ["@tailwindcss/turbopack"],
        as: "*.css",
      },
    },
  },
  // El navegador llama a /api/... del mismo sitio y Next.js lo reenvía al backend.
  // Así la cookie de renovación (SameSite=Strict, HttpOnly) funciona sin configurar CORS.
  rewrites() {
    return [{ source: "/api/:ruta*", destination: `${API_URL}/api/:ruta*` }];
  },
};

export default nextConfig;
