import { defineConfig, loadEnv } from "vite";
import react from "@vitejs/plugin-react";

export default defineConfig(({ mode }) => {
  const backendTarget = loadEnv(mode, ".", "").BACKEND_URL ?? "http://127.0.0.1:8082";

  return {
    plugins: [react()],
    resolve: {
      alias: {
        "@app": "/src/app",
        "@modules": "/src/modules",
        "@shared": "/src/shared"
      }
    },
    server: {
      port: 5173,
      proxy: {
        "/api": {
          target: backendTarget,
          changeOrigin: true
        },
        "/ws": {
          target: backendTarget.replace(/^http/, "ws"),
          ws: true
        }
      }
    }
  };
});
