import { ProtectedPage } from "../auth/ProtectedPage";
import { RegisterForm } from "../auth/RegisterForm";
import { SignInForm } from "../auth/SignInForm";
import { BotCatalog } from "../catalog/BotCatalog";
import { BotDetail } from "../catalog/BotDetail";
import "../catalog/catalog.css";
import { useAccountSession } from "../auth/useAccountSession";
import { ChatPage } from "../chat/ChatPage";
import { chatReturnPath, chatRoute } from "../chat/chatPaths";
import { AppHeader } from "./AppHeader";

export function App({
  pathname,
  search = "",
}: {
  pathname: string;
  search?: string;
}) {
  const detail = /^\/catalog\/bots\/([^/]+)$/.exec(pathname);
  const chat = chatRoute.exec(pathname);
  const returnPath = chatReturnPath(search);
  const signInLocation = chat
    ? `/sign-in?${new URLSearchParams({ next: pathname })}`
    : undefined;
  const allBots =
    pathname === "/bots" && new URLSearchParams(search).get("view") === "all";
  const protectedRoute =
    chat !== null ||
    pathname === "/admin" ||
    pathname === "/account" ||
    pathname === "/bots";
  const { session, retry, updateUsername, updateBalance, endSession } =
    useAccountSession(protectedRoute, signInLocation);

  const authForm = pathname !== "/" && detail === null && !protectedRoute;

  return (
    <main className={authForm ? "app app-narrow" : "app"}>
      <AppHeader
        session={session}
        onRetry={retry}
        onSessionEnded={endSession}
      />
      {pathname === "/" ? (
        <BotCatalog search={search} />
      ) : detail ? (
        <BotDetail botId={decodeBotId(detail[1])} />
      ) : chat ? (
        <ChatPage
          key={pathname}
          botId={decodeBotId(chat[1])}
          session={session}
          onBalanceUpdated={updateBalance}
          onSessionEnded={endSession}
        />
      ) : pathname === "/admin" ||
        pathname === "/account" ||
        pathname === "/bots" ? (
        <ProtectedPage
          key={pathname}
          adminOnly={pathname === "/admin"}
          showBots={pathname === "/bots"}
          requestAllBots={allBots}
          session={session}
          onAccountUpdated={updateUsername}
          onBalanceUpdated={updateBalance}
          onSessionEnded={endSession}
        />
      ) : pathname === "/register" ? (
        <RegisterForm returnPath={returnPath} />
      ) : (
        <SignInForm
          returnPath={returnPath}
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
