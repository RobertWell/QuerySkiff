// HEL-1019 (2026-12-15): Monaco is BUNDLED, never fetched from a CDN.
//
// Before this, @monaco-editor/react's loader fetched monaco-editor 0.55.1 at runtime from
// cdn.jsdelivr.net (its built-in default): an outside script running in our origin, an editor
// that never loads offline, and a DOMPurify (3.2.7, vendored inside that Monaco) that no
// package.json override could reach. HEL-718's dompurify override only changed the scanner's view.
//
// Now the editor comes from our own bundle (monaco-editor pinned in package.json), its worker is
// built by vite, and vite.config.ts points Monaco's vendored DOMPurify import at the dompurify
// package pinned in package.json, failing the build if any other DOMPurify reaches the bundle.
import { loader } from "@monaco-editor/react";
import * as monaco from "monaco-editor";
import EditorWorker from "monaco-editor/editor/editor.worker.js?worker";

self.MonacoEnvironment = {
  // the SQL editor needs only the base editor worker (SQL has no language service worker)
  getWorker: () => new EditorWorker(),
};

loader.config({ monaco });
