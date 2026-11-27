import { ProtectedPage } from "../auth/ProtectedPage";
import { RegisterForm } from "../auth/RegisterForm";
import { SignInForm } from "../auth/SignInForm";

export function App({
  pathname,
  search = "",
}: {
  pathname: string;
  search?: string;
}) {
  return (
    <main className="app">
      <h1>BotHub</h1>
      {pathname === "/admin" || pathname === "/account" ? (
        <ProtectedPage key={pathname} adminOnly={pathname === "/admin"} />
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
