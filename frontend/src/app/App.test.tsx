import { renderToStaticMarkup } from "react-dom/server";
import { expect, it } from "vitest";
import { App } from "./App";

it("renders the BotHub heading", () => {
  const markup = renderToStaticMarkup(<App pathname="/sign-in" />);
  expect(markup).toContain("<h1>BotHub</h1>");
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
