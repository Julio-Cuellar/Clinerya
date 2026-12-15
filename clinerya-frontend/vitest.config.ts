import { mergeConfig, defineConfig } from "vitest/config";
import viteConfig from "./vite.config";

// vite.config exporta una función (lee el modo para elegir el backend): hay que resolverla antes de combinar.
export default defineConfig((env) =>
  mergeConfig(viteConfig(env), {
    test: {
      // Los flujos con userEvent rebasan los 5 s por defecto con cobertura o con la máquina cargada.
      testTimeout: 20_000,
      include: ["src/**/*.{test,spec}.{ts,tsx}"],
      coverage: {
        provider: "v8",
        include: ["src/**/*.{ts,tsx}"],
        exclude: ["src/**/*.d.ts", "src/**/*.{test,spec}.{ts,tsx}"],
        reporter: ["text", "json-summary", "lcov", "html"]
      }
    }
  })
);
