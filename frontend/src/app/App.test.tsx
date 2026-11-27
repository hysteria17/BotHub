import { renderToStaticMarkup } from "react-dom/server";
import { expect, it } from "vitest";
import { App } from "./App";

it("renders the BotHub heading", () => {
  const markup = renderToStaticMarkup(<App pathname="/sign-in" />);
  expect(markup).toContain("<h1>BotHub</h1>");
  expect(markup).toContain('<label for="sign-in-email">Email</label>');
  expect(markup).toContain('type="password"');
});

it("waits for the account before showing protected content", () => {
  const markup = renderToStaticMarkup(<App pathname="/admin" />);
  expect(markup).toContain('role="status"');
  expect(markup).toContain("Checking sign-in status");
});
