import { execSync } from "node:child_process";
import { defineConfig, type Plugin } from "vite";

function buildId(): string {
  if (process.env.BUILD_VERSION) return process.env.BUILD_VERSION;
  try {
    return execSync("git rev-parse --short=12 HEAD", { stdio: ["ignore", "pipe", "ignore"] }).toString().trim();
  } catch {
    return "dev";
  }
}

const BUILD_ID = buildId();

const CSP =
  "default-src 'self'; connect-src 'self' ws: wss:; img-src 'self' data:; style-src 'self'; " +
  "script-src 'self'; base-uri 'none'; form-action 'none'; object-src 'none'";

/** Adds the security policy to the built page and writes version.json for the reload bar. */
function release(): Plugin {
  return {
    name: "dndc-release",
    apply: "build",
    transformIndexHtml: (html) =>
      html.replace('<meta charset="utf-8" />', `<meta charset="utf-8" />\n    <meta http-equiv="Content-Security-Policy" content="${CSP}" />`),
    generateBundle() {
      this.emitFile({ type: "asset", fileName: "version.json", source: JSON.stringify({ version: BUILD_ID }) + "\n" });
    },
  };
}

export default defineConfig({
  root: "src/client",
  base: "./",
  define: { __BUILD_ID__: JSON.stringify(BUILD_ID) },
  plugins: [release()],
  build: { outDir: "../../dist/public", emptyOutDir: true, sourcemap: true, target: "es2022" },
  server: { port: 5173 },
});
