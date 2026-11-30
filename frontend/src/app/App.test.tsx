import { renderToStaticMarkup } from "react-dom/server";
import { expect, it } from "vitest";
import { App } from "./App";

it("renders the BotHub heading", () => {
  const markup = renderToStaticMarkup(<App pathname="/sign-in" />);
  expect(markup).toContain("<h1>");
  expect(markup).toContain('href="/" aria-label="BotHub home"');
  expect(markup).toContain('<label for="sign-in-email">Email</label>');
  expect(markup).toContain('type="password"');
  expect(markup).toContain('href="/register"');
});

it.each(["/admin", "/account", "/bots"])(
  "waits for the account before showing %s",
  (pathname) => {
    const markup = renderToStaticMarkup(<App pathname={pathname} />);
    expect(markup).toContain('role="status"');
    expect(markup).toContain("Checking sign-in status");
  },
);

it("renders the registration fields and a link to sign in", () => {
  const markup = renderToStaticMarkup(<App pathname="/register" />);
  expect(markup).toContain('<label for="register-email">Email</label>');
  expect(markup).toContain('<label for="register-password">Password</label>');
  expect(markup).toContain(
    '<label for="register-passwordConfirmation">Confirm password</label>',
  );
  expect(markup).toContain('href="/sign-in"');
});

it.each([
  ["/", "Loading bots…", "Bot catalog"],
  ["/catalog/bots/9007199254740994", "Loading bot…", "Back to catalog"],
])(
  "renders the public route %s during session restoration",
  (pathname, loading, link) => {
    const markup = renderToStaticMarkup(<App pathname={pathname} />);
    expect(markup).toContain(loading);
    expect(markup).toContain(link);
    expect(markup).not.toContain("Checking sign-in status");
  },
);

it.each([
  "/",
  "/catalog/bots/1",
  "/sign-in",
  "/register",
  "/account",
  "/admin",
  "/bots",
])("offers the home link on %s during the session check", (pathname) => {
  const markup = renderToStaticMarkup(<App pathname={pathname} />);
  expect(markup).toContain('href="/" aria-label="BotHub home"');
});

it.each([
  ["/", "app"],
  ["/catalog/bots/1", "app"],
  ["/catalog/bots/1/chat", "app"],
  ["/account", "app"],
  ["/bots", "app"],
  ["/admin", "app"],
  ["/sign-in", "app app-narrow"],
  ["/register", "app app-narrow"],
])("uses the shared layout for %s", (pathname, layout) => {
  expect(renderToStaticMarkup(<App pathname={pathname} />)).toContain(
    `<main class="${layout}">`,
  );
});
