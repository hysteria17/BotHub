import { useState, type KeyboardEvent, type ReactNode } from "react";
import type { Account } from "../auth/authApi";
import { PaymentMethods } from "../payment/PaymentMethods";
import "./account.css";

const tabs = [
  { id: "profile", label: "Profile" },
  { id: "payment-methods", label: "Payment methods" },
] as const;

export function AccountView({
  account,
  profile,
  onBalanceUpdated,
  onDenied,
  onSessionEnded,
}: {
  account: Account;
  profile: ReactNode;
  onBalanceUpdated: (accountId: string, balance: number) => void;
  onDenied: () => void;
  onSessionEnded: () => void;
}) {
  const [tab, setTab] = useState<(typeof tabs)[number]["id"]>("profile");
  const [openedPayments, setOpenedPayments] = useState(false);

  function select(id: typeof tab) {
    setTab(id);
    if (id === "payment-methods") setOpenedPayments(true);
  }

  function navigate(event: KeyboardEvent<HTMLDivElement>) {
    let target: (typeof tabs)[number];
    switch (event.key) {
      case "Home":
        target = tabs[0];
        break;
      case "End":
        target = tabs[1];
        break;
      case "ArrowLeft":
      case "ArrowRight":
        target = tab === "profile" ? tabs[1] : tabs[0];
        break;
      default:
        return;
    }
    event.preventDefault();
    select(target.id);
    event.currentTarget
      .querySelector<HTMLButtonElement>(`#tab-${target.id}`)
      ?.focus();
  }

  return (
    <>
      <p role="status">
        Bottie balance <strong>{account.bottiesBalance}</strong>
      </p>
      <div
        className="account-tabs"
        role="tablist"
        aria-label="Account settings"
        onKeyDown={navigate}
      >
        {tabs.map(({ id, label }) => (
          <button
            key={id}
            type="button"
            role="tab"
            id={`tab-${id}`}
            aria-controls={`panel-${id}`}
            aria-selected={tab === id}
            tabIndex={tab === id ? 0 : -1}
            onClick={() => select(id)}
          >
            {label}
          </button>
        ))}
      </div>
      <div
        role="tabpanel"
        id="panel-profile"
        aria-labelledby="tab-profile"
        hidden={tab !== "profile"}
      >
        {profile}
      </div>
      <div
        role="tabpanel"
        id="panel-payment-methods"
        aria-labelledby="tab-payment-methods"
        hidden={tab !== "payment-methods"}
      >
        {openedPayments && (
          <PaymentMethods
            accountId={account.id}
            onBalanceUpdated={onBalanceUpdated}
            onDenied={onDenied}
            onSessionEnded={onSessionEnded}
          />
        )}
      </div>
    </>
  );
}
