import react from "@vitejs/plugin-react";
import { readFileSync } from "node:fs";
import { defineConfig, type Plugin } from "vite";

// HEL-1019: monaco-editor vendors its own DOMPurify (esm/vs/base/browser/dompurify/dompurify.js, imported
// only by domSanitize.js), so a package.json override never reaches it. Point that one import at the
// dompurify package pinned in package.json, and fail the build if any other DOMPurify is in the output.
// (dompurify's "exports" map hides its package.json from require.resolve: read the installed file itself)
const DOMPURIFY_VERSION: string = JSON.parse(
  readFileSync(new URL("./node_modules/dompurify/package.json", import.meta.url), "utf8")).version;

function pinnedDompurify(): Plugin {
  return {
    name: "hel1019-pinned-dompurify",
    enforce: "pre",
    async resolveId(source, importer, options) {
      if (source === "./dompurify/dompurify.js" && importer
          && /monaco-editor[\\/]esm[\\/]vs[\\/]base[\\/]browser[\\/]domSanitize\.js$/.test(importer)) {
        return this.resolve("dompurify", importer, { ...options, skipSelf: true });
      }
      return null;
    },
    generateBundle(_, bundle) {
      const seen = new Set<string>();
      for (const out of Object.values(bundle)) {
        const code = out.type === "chunk" ? out.code : String(out.source);
        for (const m of code.matchAll(/@license DOMPurify (\d+\.\d+\.\d+)/g)) seen.add(m[1]);
      }
      const other = [...seen].filter((v) => v !== DOMPURIFY_VERSION);
      if (other.length || !seen.has(DOMPURIFY_VERSION))
        this.error(`HEL-1019: the bundle must carry DOMPurify ${DOMPURIFY_VERSION} only; found [${[...seen].join(", ")}]`);
    },
  };
}

// Served under the gateway path — assets and router base MUST be /queryskiff/
export default defineConfig({
  base: "/queryskiff/",
  plugins: [react(), pinnedDompurify()],
  build: {
    // HEL-149: the JVM backend serves the SPA from Quarkus' static resources
    // root. This used to point at ../backend/queryskiff/static — the RETIRED
    // Python tree — so a local `vite build` wrote where nothing is served.
    // (backend-jvm/Dockerfile overrides --outDir, so images were unaffected;
    // only local builds silently went nowhere.)
    outDir: "../backend-jvm/src/main/resources/META-INF/resources/queryskiff",
    emptyOutDir: true,
  },
  server: {
    proxy: {
      "/queryskiff/api": "http://localhost:5400",
    },
  },
});
