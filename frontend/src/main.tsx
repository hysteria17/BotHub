import { StrictMode } from "react";
import { createRoot } from "react-dom/client";
import { App } from "./app/App";
import "./app/auth.css";

const root = document.getElementById("root");
if (!root) {
  throw new Error("Missing BotHub root element");
}

createRoot(root).render(
  <StrictMode>
    <App pathname={window.location.pathname} search={window.location.search} />
  </StrictMode>,
);
