import { renderToStaticMarkup } from "react-dom/server";
import { afterEach, describe, expect, it, vi } from "vitest";
import { App } from "../app/App";
import { ProtectedContent, usernameError } from "./ProtectedPage";
import { RegistrationFields, registrationFeedback } from "./RegisterForm";
import { signedInPath } from "./SignInForm";
import {
  restoreSession,
  register,
  signIn,
  signOut,
  updateUsername,
  writeError,
  type AccountAccess,
} from "./authApi";

const administrator = {
  id: "1",
  username: "sample-admin",
  isAdmin: true,
  bottiesBalance: 200,
};
const regularUser = {
  id: "2",
  username: "sample-user",
  isAdmin: false,
  bottiesBalance: 150,
};

function protectedMarkup(access: AccountAccess, adminOnly: boolean) {
  return renderToStaticMarkup(
    <ProtectedContent
      access={access}
      adminOnly={adminOnly}
      onBalanceUpdated={() => {}}
      onAccountUpdated={vi.fn()}
      onDenied={vi.fn()}
      onSessionEnded={vi.fn()}
    />,
  );
}

afterEach(() => {
  vi.unstubAllGlobals();
});

it("routes sign-in to password reset and reads the token from the URL fragment", () => {
  expect(renderToStaticMarkup(<App pathname="/sign-in" />)).toContain(
    'href="/request-password-reset">Reset password',
  );
  expect(
    renderToStaticMarkup(
      <App pathname="/reset-password" hash="#token=synthetic.jwt.value" />,
    ),
  ).toContain('type="hidden" name="token" value="synthetic.jwt.value"');
});

describe("signIn", () => {
  it("gets a CSRF token before submitting credentials", async () => {
    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce(Response.json({ token: "first-token" }))
      .mockResolvedValueOnce(Response.json(administrator));
    vi.stubGlobal("fetch", fetchMock);

    await expect(
      signIn("admin@example.test", " sample password "),
    ).resolves.toEqual({
      kind: "signed-in",
      account: administrator,
    });
    expect(fetchMock).toHaveBeenNthCalledWith(1, "/api/v1/auth/csrf-token", {
      credentials: "same-origin",
    });
    expect(fetchMock).toHaveBeenNthCalledWith(2, "/api/v1/auth/login", {
      credentials: "same-origin",
      method: "POST",
      headers: {
        "Content-Type": "application/json",
        "X-CSRF-TOKEN": "first-token",
      },
      body: JSON.stringify({
        email: "admin@example.test",
        password: " sample password ",
      }),
    });
    expect(signedInPath(administrator)).toBe("/admin");
  });

  it("fetches a new token when the user retries after CSRF rejection", async () => {
    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce(Response.json({ token: "expired-token" }))
      .mockResolvedValueOnce(
        Response.json({ code: "csrf_failed" }, { status: 403 }),
      )
      .mockResolvedValueOnce(Response.json({ token: "new-token" }))
      .mockResolvedValueOnce(Response.json(administrator));
    vi.stubGlobal("fetch", fetchMock);

    const result = await signIn("admin@example.test", "sample password");
    expect(result).toMatchObject({
      kind: "error",
      message: expect.stringContaining("Try again"),
    });
    expect(fetchMock).toHaveBeenCalledTimes(2);

    await expect(
      signIn("admin@example.test", "sample password"),
    ).resolves.toMatchObject({
      kind: "signed-in",
    });
    expect(fetchMock).toHaveBeenNthCalledWith(
      4,
      "/api/v1/auth/login",
      expect.objectContaining({
        headers: {
          "Content-Type": "application/json",
          "X-CSRF-TOKEN": "new-token",
        },
      }),
    );
  });

  it("returns the credential error for invalid sign-in", async () => {
    vi.stubGlobal(
      "fetch",
      vi
        .fn()
        .mockResolvedValueOnce(Response.json({ token: "token" }))
        .mockResolvedValueOnce(
          Response.json({ code: "invalid_credentials" }, { status: 401 }),
        ),
    );

    await expect(signIn("admin@example.test", "incorrect")).resolves.toEqual({
      kind: "error",
      message: "The email or password is incorrect.",
    });
  });
});

describe("protected account restoration", () => {
  it("renders the returned username after checking the account", async () => {
    const fetchMock = vi.fn().mockResolvedValue(Response.json(administrator));
    vi.stubGlobal("fetch", fetchMock);

    const access = await restoreSession();
    expect(fetchMock).toHaveBeenCalledWith(
      "/api/v1/users/me",
      expect.anything(),
    );
    const markup = protectedMarkup(access, true);
    expect(markup).toContain("Signed in as sample-admin.");
    expect(markup).toContain("Add model");
    expect(markup).toContain("Loading models…");
    expect(markup).not.toContain('role="tab"');
    expect(markup).not.toContain('href="/bots"');
  });

  it("requires sign-in for an unauthenticated visitor", async () => {
    vi.stubGlobal(
      "fetch",
      vi.fn().mockResolvedValue(new Response(null, { status: 401 })),
    );
    await expect(restoreSession()).resolves.toEqual({
      kind: "sign-in-required",
    });
  });

  it("denies a signed-in user without the administrator flag", async () => {
    vi.stubGlobal(
      "fetch",
      vi
        .fn()
        .mockResolvedValue(Response.json({ ...administrator, isAdmin: false })),
    );

    const markup = protectedMarkup(await restoreSession(), true);
    expect(markup).toContain("does not have administrator access");
    expect(markup).not.toContain("sample-admin");
    expect(markup).not.toContain("Models");
  });

  it("reports an unavailable session after a server or network failure", async () => {
    vi.stubGlobal(
      "fetch",
      vi.fn().mockResolvedValue(new Response(null, { status: 500 })),
    );

    await expect(restoreSession()).resolves.toEqual({ kind: "unavailable" });
    vi.stubGlobal(
      "fetch",
      vi.fn().mockRejectedValue(new TypeError("network unavailable")),
    );
    await expect(restoreSession()).resolves.toEqual({ kind: "unavailable" });
  });

  it("shows access denied for a blocked session", async () => {
    vi.stubGlobal(
      "fetch",
      vi
        .fn()
        .mockResolvedValue(
          Response.json({ code: "access_denied" }, { status: 403 }),
        ),
    );
    const markup = protectedMarkup(await restoreSession(), false);
    expect(markup).toContain("Access is denied.");
    expect(markup).not.toContain("Bottie balance");
  });

  it("restores the regular account and renders its username as text", async () => {
    const account = { ...regularUser, username: "<b>sample</b>" };
    vi.stubGlobal("fetch", vi.fn().mockResolvedValue(Response.json(account)));
    const markup = protectedMarkup(await restoreSession(), false);
    expect(markup).toContain("Signed in as &lt;b&gt;sample&lt;/b&gt;.");
    expect(markup).toContain("Bottie balance <strong>150</strong>");
    expect(markup).toContain("Save username");
  });
});

describe("registration", () => {
  it("registers with exact password strings and signs in separately", async () => {
    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce(Response.json({ token: "registration-token" }))
      .mockResolvedValueOnce(Response.json(regularUser, { status: 201 }))
      .mockResolvedValueOnce(Response.json({ token: "login-token" }))
      .mockResolvedValueOnce(Response.json(regularUser));
    vi.stubGlobal("fetch", fetchMock);

    await expect(
      register("user@example.test", " password ", " password "),
    ).resolves.toEqual(regularUser);
    expect(fetchMock).toHaveBeenNthCalledWith(2, "/api/v1/auth/register", {
      credentials: "same-origin",
      method: "POST",
      headers: {
        "Content-Type": "application/json",
        "X-CSRF-TOKEN": "registration-token",
      },
      body: JSON.stringify({
        email: "user@example.test",
        password: " password ",
        passwordConfirmation: " password ",
      }),
    });
    expect(
      renderToStaticMarkup(<App pathname="/sign-in" search="?registered=1" />),
    ).toContain("Account created. You can now sign in.");
    const result = await signIn("user@example.test", " password ");
    expect(result).toEqual({ kind: "signed-in", account: regularUser });
    expect(result.kind === "signed-in" && signedInPath(result.account)).toBe(
      "/account",
    );
    expect(fetchMock).toHaveBeenNthCalledWith(
      4,
      "/api/v1/auth/login",
      expect.objectContaining({
        headers: {
          "Content-Type": "application/json",
          "X-CSRF-TOKEN": "login-token",
        },
      }),
    );
  });

  it.each([
    [
      409,
      {
        code: "email_already_registered",
        detail: "This email is already registered.",
      },
      "register-email-error",
      "This email is already registered.",
    ],
    [
      422,
      {
        code: "validation_failed",
        errors: [
          {
            pointer: "/passwordConfirmation",
            code: "password_mismatch",
            message: "Passwords must match.",
          },
        ],
      },
      "register-passwordConfirmation-error",
      "Passwords must match.",
    ],
  ])(
    "renders field errors from a %s response",
    async (status, problem, id, message) => {
      vi.stubGlobal(
        "fetch",
        vi
          .fn()
          .mockResolvedValueOnce(Response.json({ token: "token" }))
          .mockResolvedValueOnce(Response.json(problem, { status })),
      );
      const result = await register(
        "user@example.test",
        "password",
        "different",
      ).catch(registrationFeedback);
      expect(result).toHaveProperty("fields");
      if ("fields" in result) {
        const markup = renderToStaticMarkup(
          <RegistrationFields errors={result.fields} />,
        );
        expect(markup).toContain(`aria-describedby="${id}"`);
        expect(markup).toContain(message);
      }
    },
  );
});

describe("protected writes", () => {
  it("sends a merge patch and renders the returned account", async () => {
    const account = {
      ...regularUser,
      username: " New name ",
      bottiesBalance: 200,
    };
    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce(Response.json({ token: "patch-token" }))
      .mockResolvedValueOnce(Response.json(account));
    vi.stubGlobal("fetch", fetchMock);

    const updated = await updateUsername(" New name ");
    expect(fetchMock).toHaveBeenNthCalledWith(2, "/api/v1/users/me", {
      credentials: "same-origin",
      method: "PATCH",
      headers: {
        "Content-Type": "application/merge-patch+json",
        "X-CSRF-TOKEN": "patch-token",
      },
      body: JSON.stringify({ username: " New name " }),
    });
    const markup = protectedMarkup(
      { kind: "allowed", account: updated },
      false,
    );
    expect(markup).toContain('value=" New name "');
    expect(markup).toContain("Bottie balance <strong>200</strong>");
  });

  it("takes the username field error from a rejected edit", async () => {
    vi.stubGlobal(
      "fetch",
      vi
        .fn()
        .mockResolvedValueOnce(Response.json({ token: "token" }))
        .mockResolvedValueOnce(
          Response.json(
            {
              code: "validation_failed",
              errors: [
                {
                  pointer: "/username",
                  code: "blank",
                  message: "Enter a username.",
                },
              ],
            },
            { status: 422 },
          ),
        ),
    );
    await expect(updateUsername("  ").catch(usernameError)).resolves.toBe(
      "Enter a username.",
    );
  });

  it.each([204, 401])(
    "ends the local session flow after logout returns %s",
    async (status) => {
      const fetchMock = vi
        .fn()
        .mockResolvedValueOnce(Response.json({ token: "logout-token" }))
        .mockResolvedValueOnce(new Response(null, { status }));
      vi.stubGlobal("fetch", fetchMock);
      await expect(signOut()).resolves.toBeUndefined();
      expect(fetchMock).toHaveBeenNthCalledWith(2, "/api/v1/auth/logout", {
        credentials: "same-origin",
        method: "POST",
        headers: { "X-CSRF-TOKEN": "logout-token" },
      });
    },
  );

  it("lets the user retry a CSRF rejection with a fresh token", async () => {
    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce(Response.json({ token: "expired-token" }))
      .mockResolvedValueOnce(
        Response.json({ code: "csrf_failed" }, { status: 403 }),
      )
      .mockResolvedValueOnce(Response.json({ token: "fresh-token" }))
      .mockResolvedValueOnce(new Response(null, { status: 204 }));
    vi.stubGlobal("fetch", fetchMock);
    await expect(
      signOut().catch((error) => writeError(error, "Sign out failed.")),
    ).resolves.toBe("The security token expired. Try again.");
    expect(fetchMock).toHaveBeenCalledTimes(2);
    await expect(signOut()).resolves.toBeUndefined();
    expect(fetchMock).toHaveBeenNthCalledWith(
      4,
      "/api/v1/auth/logout",
      expect.objectContaining({
        headers: { "X-CSRF-TOKEN": "fresh-token" },
      }),
    );
  });
});
