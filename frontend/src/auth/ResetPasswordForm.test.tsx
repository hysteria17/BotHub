import {
  Children,
  isValidElement,
  type ReactNode,
  type SubmitEvent,
} from "react";
import { renderToStaticMarkup } from "react-dom/server";
import { afterEach, expect, it, vi } from "vitest";
import { HookRender } from "../test/HookRender";
import { ResetPasswordForm } from "./ResetPasswordForm";
import { RequestPasswordResetForm } from "./RequestPasswordResetForm";

function submitter(tree: ReactNode) {
  if (isValidElement<{ children?: ReactNode }>(tree)) {
    for (const child of Children.toArray(tree.props.children)) {
      if (
        isValidElement<{
          onSubmit: (event: SubmitEvent<HTMLFormElement>) => Promise<void>;
        }>(child) &&
        child.type === "form"
      ) {
        return child.props.onSubmit;
      }
    }
  }
  throw new Error("Expected a reset form");
}

function mockForm(values: Record<string, string>) {
  const reset = vi.fn();
  vi.stubGlobal(
    "FormData",
    class {
      get(name: string) {
        return values[name];
      }
    },
  );
  return {
    currentTarget: { reset },
    preventDefault: vi.fn(),
  } as unknown as SubmitEvent<HTMLFormElement>;
}

afterEach(() => vi.unstubAllGlobals());

it("sends the hidden token and both passwords only when the form is submitted", async () => {
  const fetchMock = vi
    .fn()
    .mockResolvedValueOnce(Response.json({ token: "csrf" }))
    .mockResolvedValueOnce(new Response(null, { status: 204 }));
  vi.stubGlobal("fetch", fetchMock);
  const replace = vi.fn();
  vi.stubGlobal("window", { location: { replace } });
  const form = new HookRender(() =>
    ResetPasswordForm({ token: "synthetic.jwt.value" }),
  );
  const tree = form.render();
  expect(renderToStaticMarkup(tree)).toContain(
    'type="hidden" name="token" value="synthetic.jwt.value"',
  );
  expect(fetchMock).not.toHaveBeenCalled();

  const values = {
    token: "synthetic.jwt.value",
    password: "new-password",
    passwordConfirmation: "new-password",
  };
  const submit = submitter(tree);
  await Promise.all([submit(mockForm(values)), submit(mockForm(values))]);
  expect(fetchMock).toHaveBeenCalledTimes(2);
  expect(fetchMock).toHaveBeenNthCalledWith(
    2,
    "/api/v1/auth/password-reset/confirm",
    expect.objectContaining({
      body: JSON.stringify(values),
      headers: { "Content-Type": "application/json", "X-CSRF-TOKEN": "csrf" },
    }),
  );
  expect(replace).toHaveBeenCalledWith("/sign-in?passwordReset=1");
});

it("shows a missing link and rejects mismatched passwords without an API request", async () => {
  const fetchMock = vi.fn();
  vi.stubGlobal("fetch", fetchMock);
  const missing = new HookRender(() => ResetPasswordForm({ token: null }));
  expect(renderToStaticMarkup(missing.render())).toContain(
    "This password reset link is invalid or has expired.",
  );
  const form = new HookRender(() =>
    ResetPasswordForm({ token: "synthetic-token" }),
  );
  await submitter(form.render())(
    mockForm({
      token: "synthetic-token",
      password: "one",
      passwordConfirmation: "two",
    }),
  );
  expect(renderToStaticMarkup(form.render())).toContain(
    "Passwords must match.",
  );
  expect(fetchMock).not.toHaveBeenCalled();
});

it("removes the form and offers a new link when confirmation rejects the token", async () => {
  vi.stubGlobal(
    "fetch",
    vi
      .fn()
      .mockResolvedValueOnce(Response.json({ token: "csrf" }))
      .mockResolvedValueOnce(
        Response.json(
          {
            code: "validation_failed",
            errors: [
              {
                pointer: "/token",
                code: "invalid_reset_token",
                message: "Invalid link.",
              },
            ],
          },
          { status: 422 },
        ),
      ),
  );
  const form = new HookRender(() =>
    ResetPasswordForm({ token: "synthetic-token" }),
  );
  await submitter(form.render())(
    mockForm({
      token: "synthetic-token",
      password: "new-password",
      passwordConfirmation: "new-password",
    }),
  );
  const markup = renderToStaticMarkup(form.render());
  expect(markup).toContain(
    "This password reset link is invalid or has expired.",
  );
  expect(markup).toContain('href="/request-password-reset">Request a new link');
  expect(markup).not.toContain('name="token"');
});

it("shows the generic response from the reset request", async () => {
  const message =
    "If the account is eligible, a password reset link will be generated.";
  const fetchMock = vi
    .fn()
    .mockResolvedValueOnce(Response.json({ token: "csrf" }))
    .mockResolvedValueOnce(Response.json({ message }, { status: 202 }));
  vi.stubGlobal("fetch", fetchMock);
  const form = new HookRender(RequestPasswordResetForm);
  await submitter(form.render())(mockForm({ email: "account@example.test" }));
  expect(fetchMock).toHaveBeenNthCalledWith(
    2,
    "/api/v1/auth/password-reset/request",
    expect.objectContaining({
      body: JSON.stringify({ email: "account@example.test" }),
    }),
  );
  expect(renderToStaticMarkup(form.render())).toContain(message);
});
