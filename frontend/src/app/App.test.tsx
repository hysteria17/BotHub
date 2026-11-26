import { renderToStaticMarkup } from "react-dom/server";
import { expect, it } from "vitest";
import { App } from "./App";

it("renders the BotHub heading", () => {
  expect(renderToStaticMarkup(<App />)).toContain("<h1>BotHub</h1>");
});
