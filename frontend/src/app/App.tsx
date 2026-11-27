import { AdminPage } from "../auth/AdminPage";
import { SignInForm } from "../auth/SignInForm";

export function App({ pathname }: { pathname: string }) {
  return (
    <main className="app">
      <h1>BotHub</h1>
      {pathname === "/admin" ? <AdminPage /> : <SignInForm />}
    </main>
  );
}
