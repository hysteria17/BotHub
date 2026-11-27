import { useEffect, useState } from "react";
import { checkAdminAccess, type AdminAccess } from "./authApi";

export function AdminPage() {
  const [access, setAccess] = useState<AdminAccess>({ kind: "loading" });
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    const controller = new AbortController();
    void checkAdminAccess(controller.signal).then((result) => {
      if (controller.signal.aborted) {
        return;
      }
      if (result.kind === "sign-in-required") {
        window.location.replace("/sign-in");
        return;
      }
      setAccess(result);
    });
    return () => controller.abort();
  }, [attempt]);

  return (
    <section className="auth-panel" aria-labelledby="admin-title">
      <h2 id="admin-title">Administration</h2>
      <AdminContent
        access={access}
        onRetry={() => {
          setAccess({ kind: "loading" });
          setAttempt((previous) => previous + 1);
        }}
      />
    </section>
  );
}

export function AdminContent({
  access,
  onRetry,
}: {
  access: AdminAccess;
  onRetry: () => void;
}) {
  switch (access.kind) {
    case "allowed":
      return <p>Signed in as {access.account.username}.</p>;
    case "denied":
      return (
        <p role="alert">This account does not have administrator access.</p>
      );
    case "unavailable":
      return (
        <>
          <p role="alert">Could not check your sign-in status.</p>
          <button type="button" onClick={onRetry}>
            Try again
          </button>
        </>
      );
    case "sign-in-required":
    case "loading":
      return <p role="status">Checking sign-in status…</p>;
  }
}
