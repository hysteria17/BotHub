import { useEffect, useState } from "react";
import { ApiError, request } from "../auth/authApi";

type Result<T> =
  | { kind: "loading" }
  | { kind: "loaded"; data: T }
  | { kind: "unavailable" }
  | { kind: "error" };

export function useCatalogRequest<T>(path: string) {
  const [attempt, setAttempt] = useState(0);
  const [response, setResponse] = useState<{
    path: string;
    attempt: number;
    result: Result<T>;
  }>();

  useEffect(() => {
    const controller = new AbortController();
    const complete = (result: Result<T>) => {
      if (!controller.signal.aborted) setResponse({ path, attempt, result });
    };
    void request<T>(path, { signal: controller.signal }).then(
      (data) => complete({ kind: "loaded", data }),
      (error: unknown) =>
        complete(
          error instanceof ApiError && error.status === 404
            ? { kind: "unavailable" }
            : { kind: "error" },
        ),
    );
    return () => controller.abort();
  }, [path, attempt]);

  const result: Result<T> =
    response?.path === path && response.attempt === attempt
      ? response.result
      : { kind: "loading" };
  return { result, retry: () => setAttempt((previous) => previous + 1) };
}
