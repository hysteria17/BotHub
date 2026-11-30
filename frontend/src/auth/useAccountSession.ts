import { useCallback, useEffect, useState } from "react";
import { restoreSession, type Account, type AccountAccess } from "./authApi";

export function useAccountSession(protectedRoute: boolean) {
  const [session, setSession] = useState<AccountAccess>({ kind: "loading" });
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    const controller = new AbortController();
    void restoreSession(controller.signal).then((restored) => {
      if (controller.signal.aborted) return;
      setSession(restored);
      if (protectedRoute && restored.kind === "sign-in-required") {
        window.location.replace("/sign-in");
      }
    });
    return () => controller.abort();
  }, [attempt, protectedRoute]);

  function retry() {
    setSession({ kind: "loading" });
    setAttempt((previous) => previous + 1);
  }

  const updateAccount = useCallback((account: Account) => {
    setSession((current) =>
      current.kind === "allowed" && current.account.id === account.id
        ? { kind: "allowed", account }
        : current,
    );
  }, []);

  const endSession = useCallback(() => {
    setSession({ kind: "sign-in-required" });
    window.location.replace("/sign-in");
  }, []);

  return { session, retry, updateAccount, endSession };
}
