export interface Account {
  id: string;
  username: string;
  isAdmin: boolean;
  bottiesBalance: number;
}

export interface FieldError {
  pointer: string;
  code: string;
  message: string;
}

export class ApiError extends Error {
  constructor(
    readonly status: number,
    readonly code: string | undefined,
    readonly detail: string | undefined,
    readonly errors: FieldError[],
  ) {
    super(`BotHub API returned ${status}`);
  }
}

export function request(
  path: string,
  options: RequestInit,
  empty: true,
): Promise<void>;
export function request<T>(path: string, options?: RequestInit): Promise<T>;
export async function request(
  path: string,
  options?: RequestInit,
  empty?: true,
) {
  const response = await fetch(`/api/v1${path}`, {
    credentials: "same-origin",
    ...options,
  });
  if (!response.ok) {
    const problem = (await response.json().catch(() => null)) as {
      code?: string;
      detail?: string;
      errors?: FieldError[];
    } | null;
    throw new ApiError(
      response.status,
      problem?.code,
      problem?.detail,
      problem?.errors ?? [],
    );
  }
  if (empty && response.status === 204) {
    return;
  }
  return response.json();
}

export async function withCsrf(options: RequestInit): Promise<RequestInit> {
  const { token } = await request<{ token: string }>("/auth/csrf-token");
  return {
    ...options,
    headers: { ...options.headers, "X-CSRF-TOKEN": token },
  };
}

export async function register(
  email: string,
  password: string,
  passwordConfirmation: string,
) {
  return request<Account>(
    "/auth/register",
    await withCsrf({
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ email, password, passwordConfirmation }),
    }),
  );
}

export async function updateUsername(username: string) {
  return request<Account>(
    "/users/me",
    await withCsrf({
      method: "PATCH",
      headers: { "Content-Type": "application/merge-patch+json" },
      body: JSON.stringify({ username }),
    }),
  );
}

export async function requestPasswordReset(email: string) {
  return request<{ message: string }>(
    "/auth/password-reset/request",
    await withCsrf({
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ email }),
    }),
  );
}

export async function confirmPasswordReset(
  token: string,
  password: string,
  passwordConfirmation: string,
) {
  return request(
    "/auth/password-reset/confirm",
    await withCsrf({
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ token, password, passwordConfirmation }),
    }),
    true,
  );
}

export async function signOut() {
  try {
    await request("/auth/logout", await withCsrf({ method: "POST" }), true);
  } catch (error) {
    if (!(error instanceof ApiError && error.status === 401)) {
      throw error;
    }
  }
}

export function writeError(error: unknown, fallback: string) {
  if (error instanceof ApiError) {
    if (error.code === "csrf_failed") {
      return "The security token expired. Try again.";
    }
    if (error.code === "access_denied") {
      return "Access is denied.";
    }
  }
  return fallback;
}

export type SignInResult =
  { kind: "signed-in"; account: Account } | { kind: "error"; message: string };

export async function signIn(
  email: string,
  password: string,
): Promise<SignInResult> {
  try {
    const account = await request<Account>(
      "/auth/login",
      await withCsrf({
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ email, password }),
      }),
    );
    return { kind: "signed-in", account };
  } catch (error) {
    if (error instanceof ApiError) {
      switch (error.code) {
        case "invalid_credentials":
          return {
            kind: "error",
            message: "The email or password is incorrect.",
          };
        case "validation_failed":
          return {
            kind: "error",
            message: "Enter a valid email and password.",
          };
        case "csrf_failed":
          return {
            kind: "error",
            message: "Your sign-in session expired. Try again.",
          };
      }
    }
    return { kind: "error", message: "Could not sign in. Try again." };
  }
}

export type AccountAccess =
  | { kind: "loading" }
  | { kind: "allowed"; account: Account }
  | { kind: "sign-in-required" }
  | { kind: "denied" }
  | { kind: "unavailable" };

export async function restoreSession(
  signal?: AbortSignal,
): Promise<AccountAccess> {
  try {
    const account = await request<Account>("/users/me", { signal });
    return { kind: "allowed", account };
  } catch (error) {
    if (error instanceof ApiError && error.status === 401) {
      return { kind: "sign-in-required" };
    }
    if (error instanceof ApiError && error.status === 403) {
      return { kind: "denied" };
    }
    return { kind: "unavailable" };
  }
}
