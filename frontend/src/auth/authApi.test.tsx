import { renderToStaticMarkup } from "react-dom/server";
import { afterEach, describe, expect, it, vi } from "vitest";
import { AdminContent } from "./AdminPage";
import { checkAdminAccess, signIn } from "./authApi";

const administrator = { id: "1", username: "sample-admin", isAdmin: true };

afterEach(() => {
  vi.unstubAllGlobals();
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

describe("checkAdminAccess", () => {
  it("renders the returned username after checking the account", async () => {
    const fetchMock = vi.fn().mockResolvedValue(Response.json(administrator));
    vi.stubGlobal("fetch", fetchMock);

    const access = await checkAdminAccess();
    expect(fetchMock).toHaveBeenCalledWith(
      "/api/v1/users/me",
      expect.anything(),
    );
    expect(
      renderToStaticMarkup(<AdminContent access={access} onRetry={vi.fn()} />),
    ).toContain("Signed in as sample-admin.");
  });

  it("requires sign-in for an unauthenticated visitor", async () => {
    vi.stubGlobal(
      "fetch",
      vi.fn().mockResolvedValue(new Response(null, { status: 401 })),
    );
    await expect(checkAdminAccess()).resolves.toEqual({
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

    const access = await checkAdminAccess();
    const markup = renderToStaticMarkup(
      <AdminContent access={access} onRetry={vi.fn()} />,
    );
    expect(markup).toContain("does not have administrator access");
    expect(markup).not.toContain("sample-admin");
  });

  it("offers a retry after a server failure", async () => {
    vi.stubGlobal(
      "fetch",
      vi.fn().mockResolvedValue(new Response(null, { status: 500 })),
    );

    const access = await checkAdminAccess();
    expect(
      renderToStaticMarkup(<AdminContent access={access} onRetry={vi.fn()} />),
    ).toContain("Try again");
  });
});
