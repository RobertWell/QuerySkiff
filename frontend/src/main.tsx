import React from "react";
import ReactDOM from "react-dom/client";
import "./monacoSetup";   // HEL-1019: the bundled Monaco, before the first <Editor>
import App from "./App";

ReactDOM.createRoot(document.getElementById("root")!).render(
  <React.StrictMode>
    <App />
  </React.StrictMode>,
);
