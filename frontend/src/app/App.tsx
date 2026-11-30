import { ProtectedPage } from "../auth/ProtectedPage";
import { RegisterForm } from "../auth/RegisterForm";
import { SignInForm } from "../auth/SignInForm";
import { BotCatalog } from "../catalog/BotCatalog";
import { BotDetail } from "../catalog/BotDetail";
import "../catalog/catalog.css";
import { useAccountSession } from "../auth/useAccountSession";
import { AppHeader } from "./AppHeader";

export function App({
  pathname,
  search = "",
}: {
  pathname: string;
  search?: string;
}) {
  const detail = /^\/catalog\/bots\/([^/]+)$/.exec(pathname);
  const publicCatalog = pathname === "/" || detail !== null;
  const protectedRoute =
    pathname === "/admin" || pathname === "/account" || pathname === "/bots";
  const { session, retry, updateAccount, endSession } =
    useAccountSession(protectedRoute);

  return (
    <main className={publicCatalog ? "app catalog-app" : "app"}>
      <AppHeader
        session={session}
        onRetry={retry}
        onSessionEnded={endSession}
      />
      {pathname === "/" ? (
        <BotCatalog search={search} />
      ) : detail ? (
        <BotDetail botId={decodeBotId(detail[1])} />
      ) : pathname === "/admin" ||
        pathname === "/account" ||
        pathname === "/bots" ? (
        <ProtectedPage
          key={pathname}
          adminOnly={pathname === "/admin"}
          showBots={pathname === "/bots"}
          session={session}
          onAccountUpdated={updateAccount}
          onSessionEnded={endSession}
        />
      ) : pathname === "/register" ? (
        <RegisterForm />
      ) : (
        <SignInForm
          registered={new URLSearchParams(search).get("registered") === "1"}
        />
      )}
    </main>
  );
}

function decodeBotId(segment: string) {
  try {
    return decodeURIComponent(segment);
  } catch {
    return segment;
  }
}
