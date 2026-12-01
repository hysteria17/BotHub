import { useCallback, useEffect, useState } from "react";
import { restoreSession, type Account, type AccountAccess } from "./authApi";

export function useAccountSession(
  protectedRoute: boolean,
  signInLocation = "/sign-in",
) {
  const [session, setSession] = useState<AccountAccess>({ kind: "loading" });
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    const controller = new AbortController();
    void restoreSession(controller.signal).then((restored) => {
      if (controller.signal.aborted) return;
      setSession(restored);
      if (protectedRoute && restored.kind === "sign-in-required") {
        window.location.replace(signInLocation);
      }
    });
    return () => controller.abort();
  }, [attempt, protectedRoute, signInLocation]);

  function retry() {
    setSession({ kind: "loading" });
    setAttempt((previous) => previous + 1);
  }

  const updateUsername = useCallback((account: Account) => {
    setSession((current) =>
      current.kind === "allowed" && current.account.id === account.id
        ? {
            kind: "allowed",
            account: { ...current.account, username: account.username },
          }
        : current,
    );
  }, []);

  const endSession = useCallback(() => {
    setSession({ kind: "sign-in-required" });
    window.location.replace(signInLocation);
  }, [signInLocation]);

  const updateBalance = useCallback(
    (accountId: string, bottiesBalance: number) => {
      setSession((current) =>
        current.kind === "allowed" && current.account.id === accountId
          ? { kind: "allowed", account: { ...current.account, bottiesBalance } }
          : current,
      );
    },
    [],
  );

  return { session, retry, updateUsername, updateBalance, endSession };
}
