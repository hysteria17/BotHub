export interface Account {
  id: string;
  username: string;
  isAdmin: boolean;
}

class ApiError extends Error {
  constructor(
    readonly status: number,
    readonly code: string | undefined,
  ) {
    super(`BotHub API returned ${status}`);
  }
}

async function request<T>(path: string, options?: RequestInit): Promise<T> {
  const response = await fetch(`/api/v1${path}`, {
    credentials: "same-origin",
    ...options,
  });
  if (!response.ok) {
    const problem = (await response.json().catch(() => null)) as {
      code?: string;
    } | null;
    throw new ApiError(response.status, problem?.code);
  }
  return (await response.json()) as T;
}

export type SignInResult =
  { kind: "signed-in"; account: Account } | { kind: "error"; message: string };

export async function signIn(
  email: string,
  password: string,
): Promise<SignInResult> {
  try {
    const { token } = await request<{ token: string }>("/auth/csrf-token");
    const account = await request<Account>("/auth/login", {
      method: "POST",
      headers: { "Content-Type": "application/json", "X-CSRF-TOKEN": token },
      body: JSON.stringify({ email, password }),
    });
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

export type AdminAccess =
  | { kind: "loading" }
  | { kind: "allowed"; account: Account }
  | { kind: "sign-in-required" }
  | { kind: "denied" }
  | { kind: "unavailable" };

export async function checkAdminAccess(
  signal?: AbortSignal,
): Promise<AdminAccess> {
  try {
    const account = await request<Account>("/users/me", { signal });
    return account.isAdmin ? { kind: "allowed", account } : { kind: "denied" };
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
