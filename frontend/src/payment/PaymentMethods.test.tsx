import { isValidElement, type ReactElement, type ReactNode } from "react";
import { afterEach, expect, it, vi } from "vitest";
import { HookRender } from "../test/HookRender";
import { AccountView } from "../account/AccountView";
import { App } from "../app/App";
import { ProtectedPage, ProtectedContent } from "../auth/ProtectedPage";
import { CardEditor } from "./CardEditor";
import { Checkout } from "./Checkout";
import { PaymentMethods } from "./PaymentMethods";
import type {
  BottiePackage,
  CardDetails,
  CardFields,
  CardSummary,
} from "./paymentApi";

const account = {
  id: "51",
  username: "Payment tester",
  isAdmin: false,
  bottiesBalance: 150,
};
const card = {
  id: "9007199254740993",
  displayName: "First test card",
  maskedCardNumber: "****0042",
  expirationMonth: "saved month",
  expirationYear: "saved year",
};
const second = {
  ...card,
  id: "9007199254740994",
  displayName: "Second test card",
};
const packages: BottiePackage[] = [
  {
    id: "botties-200",
    bottiesAmount: 200,
    price: { amountMinor: 500, currency: "USD" },
  },
  {
    id: "botties-500",
    bottiesAmount: 500,
    price: { amountMinor: 1000, currency: "USD" },
  },
  {
    id: "botties-1000",
    bottiesAmount: 1000,
    price: { amountMinor: 2000, currency: "USD" },
  },
];
const cardPath = "/api/v1/payment-cards";
const checkoutPath = "/api/v1/bottie-purchases";
const accountPath = "/api/v1/users/me";

type Event = { preventDefault: () => void };
type Props = {
  children?: ReactNode;
  id?: string;
  disabled?: boolean;
  hidden?: boolean;
  value?: string;
  type?: string;
  "aria-label"?: string;
  "aria-selected"?: boolean;
  "aria-invalid"?: boolean;
  onClick?: () => unknown;
  onChange?: (event: { target: { value: string } }) => void;
  onSubmit?: (event: Event) => unknown;
  onKeyDown?: (event: Event & { key: string; currentTarget: unknown }) => void;
};

function elements(node: ReactNode): ReactElement<Props>[] {
  if (Array.isArray(node)) return node.flatMap(elements);
  return isValidElement<Props>(node)
    ? [node, ...elements(node.props.children)]
    : [];
}

function content(node: ReactNode): string {
  if (Array.isArray(node)) return node.map(content).join("");
  if (isValidElement<Props>(node)) return content(node.props.children);
  return typeof node === "string" || typeof node === "number"
    ? String(node)
    : "";
}

function control(
  tree: ReactNode,
  type: string,
  label?: string,
  key: "id" | "aria-label" | "children" = "children",
) {
  const result = elements(tree).find(
    (element) =>
      element.type === type &&
      (label === undefined || content(element.props[key]) === label),
  );
  expect(result, label ?? type).toBeDefined();
  return result!.props;
}

function button(view: HookRender, label: string, accessibleName = false) {
  return control(
    view.render(),
    "button",
    label,
    accessibleName ? "aria-label" : "children",
  );
}

function field(view: HookRender, type: "select" | "input", id: string) {
  return control(view.render(), type, id, "id");
}

function enter(
  view: HookRender,
  id: string,
  value: string,
  type: "select" | "input" = "input",
) {
  field(view, type, id).onChange!({ target: { value } });
}

function submit(view: HookRender) {
  return control(view.render(), "form").onSubmit!({ preventDefault() {} });
}

function child(parent: HookRender, component?: unknown) {
  return new HookRender(() => {
    const tree = parent.render();
    const element = component
      ? elements(tree).find(({ type }) => type === component)!
      : (tree as ReactElement);
    return (element.type as (props: unknown) => ReactNode)(element.props);
  });
}

function settle() {
  return new Promise<void>((resolve) => setTimeout(resolve, 0));
}

function goodCardPage(items: CardSummary[], page = 0, hasNext = false) {
  return Response.json({ items, page, pageSize: 25, hasNext });
}

function problem(
  status: number,
  code: string,
  detail?: string,
  errors: object[] = [],
) {
  return Response.json({ code, detail, errors }, { status });
}

function mockPayments(
  route: (
    path: string,
    options?: RequestInit,
  ) => Response | Promise<Response> | undefined,
) {
  let csrf = 0;
  const fetch = vi.fn<typeof globalThis.fetch>(async (url, options) => {
    const path = String(url);
    const result = route(path, options);
    if (result) return result;
    if (path === "/api/v1/auth/csrf-token")
      return Response.json({ token: `csrf-${++csrf}` });
    if (path === "/api/v1/bottie-packages")
      return Response.json({ items: packages });
    if (path === accountPath && !options?.method) return Response.json(account);
    throw new Error(`Unexpected request ${path}`);
  });
  vi.stubGlobal("fetch", fetch);
  return fetch;
}

function writes(
  fetch: ReturnType<typeof mockPayments>,
  path: string,
  method: string,
) {
  return fetch.mock.calls
    .filter(([url, options]) => url === path && options?.method === method)
    .map(([, options]) => options!);
}

function paymentView() {
  const onBalanceUpdated = vi.fn();
  const onDenied = vi.fn();
  const onSessionEnded = vi.fn();
  const payment = new HookRender(() =>
    PaymentMethods({
      accountId: account.id,
      onBalanceUpdated,
      onDenied,
      onSessionEnded,
    }),
  );
  return {
    payment,
    checkout: child(payment, Checkout),
    onBalanceUpdated,
    onDenied,
    onSessionEnded,
  };
}

function selectPurchase(checkout: HookRender, id = card.id) {
  enter(checkout, "bottie-package", "botties-500", "select");
  enter(checkout, "checkout-card", id, "select");
  submit(checkout);
}

afterEach(() => vi.unstubAllGlobals());

it("uses Profile by default, supports keyboard tab navigation, and preserves the username workflow", async () => {
  const fetch = mockPayments((path, options) =>
    path === accountPath && options?.method === "PATCH"
      ? Response.json({ ...account, username: "Renamed tester" })
      : undefined,
  );
  const app = new HookRender(() => App({ pathname: "/account" }));
  const protectedPage = child(app, ProtectedPage);
  const protectedContent = child(protectedPage, ProtectedContent);
  app.render();
  await settle();
  const signedIn = child(protectedContent);
  const accountView = child(signedIn, AccountView);
  expect(button(accountView, "Profile")["aria-selected"]).toBe(true);
  expect(content(accountView.render())).toContain("Bottie balance 150");

  const focus = vi.fn();
  const querySelector = vi.fn(() => ({ focus }));
  const preventDefault = vi.fn();
  const tablist = elements(accountView.render()).find(
    ({ props }) => props["aria-label"] === "Account settings",
  )!;
  tablist.props.onKeyDown!({
    key: "ArrowRight",
    preventDefault,
    currentTarget: { querySelector },
  });
  expect(querySelector).toHaveBeenCalledWith("#tab-payment-methods");
  expect(focus).toHaveBeenCalledOnce();
  expect(button(accountView, "Payment methods")["aria-selected"]).toBe(true);
  expect(
    control(accountView.render(), "div", "panel-profile", "id").hidden,
  ).toBe(true);
  expect(content(accountView.render())).toContain("Bottie balance 150");
  button(accountView, "Profile").onClick!();
  expect(
    control(accountView.render(), "div", "panel-profile", "id").hidden,
  ).toBe(false);

  enter(accountView, "account-username", "Renamed tester");
  await submit(accountView);
  expect(
    JSON.parse(String(writes(fetch, accountPath, "PATCH")[0].body)),
  ).toEqual({ username: "Renamed tester" });
  expect(content(accountView.render())).toContain("Username saved.");
  expect(content(signedIn.render())).toContain("Signed in as Renamed tester.");
});

it("shows empty cards and a checkout prompt, then can retry paginated card and package reads", async () => {
  let fail = true;
  let paginated = false;
  mockPayments((path) => {
    if (path === "/api/v1/bottie-packages" && fail)
      return problem(500, "internal_error");
    if (path === `${cardPath}?page=0`) {
      if (fail) return problem(500, "internal_error");
      return paginated ? goodCardPage([card], 0, true) : goodCardPage([]);
    }
    if (path === `${cardPath}?page=1`) return goodCardPage([second], 1);
  });
  const { payment, checkout } = paymentView();
  expect(content(payment.render())).toContain("Loading cards");
  expect(content(checkout.render())).toContain("Loading Bottie packages");
  await settle();
  fail = false;
  button(payment, "Retry cards").onClick!();
  button(checkout, "Retry packages").onClick!();
  checkout.render();
  await settle();
  expect(content(payment.render())).toContain("No saved cards.");
  expect(content(checkout.render())).toContain(
    "Add a test card to buy Botties.",
  );
  expect(button(checkout, "Review purchase").disabled).toBe(true);
  expect(content(checkout.render())).toContain("500 Botties · $10.00 USD");

  // Reopen the views with cards saved in the account.
  paginated = true;
  const reopened = paymentView();
  reopened.checkout.render();
  await settle();
  expect(content(reopened.payment.render())).toContain(card.displayName);
  button(reopened.payment, "Load more cards").onClick!();
  reopened.payment.render();
  await settle();
  expect(content(reopened.checkout.render())).toContain(second.displayName);
  expect(content(reopened.payment.render())).not.toContain("Load more cards");
});

it("adds and edits cards with field errors, write-only inputs, and fresh CSRF on an explicit retry", async () => {
  let saved: CardDetails | undefined;
  let attempts = 0;
  const fetch = mockPayments((path, options) => {
    if (path === `${cardPath}?page=0`)
      return goodCardPage(saved ? [saved] : []);
    if (path === cardPath && options?.method === "POST") {
      if (++attempts === 1)
        return problem(422, "validation_failed", undefined, [
          { pointer: "/cvc", message: "Enter an accepted test CVC." },
        ]);
      if (attempts === 2) return problem(403, "csrf_failed");
      saved = card;
      return Response.json(card, { status: 201 });
    }
    if (path === `${cardPath}/${card.id}` && options?.method === "PATCH") {
      const fields = JSON.parse(String(options.body)) as Partial<CardFields>;
      const previous = saved ?? card;
      saved = {
        ...previous,
        displayName: fields.displayName ?? previous.displayName,
        expirationMonth: fields.expirationMonth ?? previous.expirationMonth,
        expirationYear: fields.expirationYear ?? previous.expirationYear,
        maskedCardNumber: fields.cardNumber
          ? "****0066"
          : previous.maskedCardNumber,
      };
      return Response.json(saved);
    }
    if (path === `${cardPath}/${card.id}`) return Response.json(saved);
  });
  const { payment, checkout } = paymentView();
  checkout.render();
  await settle();
  button(payment, "Add card").onClick!();
  const editor = child(payment, CardEditor);
  await submit(editor);
  expect(field(editor, "input", "payment-cardNumber")["aria-invalid"]).toBe(
    true,
  );
  expect(writes(fetch, cardPath, "POST")).toHaveLength(0);

  const initialFields = {
    displayName: card.displayName,
    cardNumber: "synthetic-number-0042",
    expirationMonth: card.expirationMonth,
    expirationYear: card.expirationYear,
    cvc: "test-cvc-value",
  };
  for (const [name, value] of Object.entries(initialFields))
    enter(editor, `payment-${name}`, value);
  expect(field(editor, "input", "payment-cardNumber").type).toBe("password");
  await submit(editor);
  expect(content(editor.render())).toContain("Enter an accepted test CVC.");
  expect(field(editor, "input", "payment-cvc").value).toBe(initialFields.cvc);
  await submit(editor);
  expect(content(editor.render())).toContain("The security token expired.");
  await submit(editor);
  expect(
    elements(payment.render()).some(({ type }) => type === CardEditor),
  ).toBe(false);
  const creation = writes(fetch, cardPath, "POST");
  expect(
    creation.map((request) => new Headers(request.headers).get("X-CSRF-TOKEN")),
  ).toEqual(["csrf-1", "csrf-2", "csrf-3"]);
  expect(JSON.parse(String(creation[2].body))).toEqual(initialFields);
  await settle();
  expect(content(checkout.render())).toContain("First test card · ****0042");

  button(payment, `Edit ${card.displayName}`, true).onClick!();
  const editing = child(payment, CardEditor);
  expect(content(editing.render())).toContain("Loading card details");
  await settle();
  expect(field(editing, "input", "payment-displayName").value).toBe(
    card.displayName,
  );
  expect(field(editing, "input", "payment-expirationMonth").value).toBe(
    card.expirationMonth,
  );
  expect(field(editing, "input", "payment-cardNumber").value).toBe("");
  expect(field(editing, "input", "payment-cvc").value).toBe("");
  enter(editing, "payment-displayName", "Edited card");
  await submit(editing);
  const patchCalls = () => writes(fetch, `${cardPath}/${card.id}`, "PATCH");
  expect(new Headers(patchCalls()[0].headers).get("Content-Type")).toBe(
    "application/merge-patch+json",
  );
  expect(JSON.parse(String(patchCalls()[0].body))).toEqual({
    displayName: "Edited card",
  });
  payment.render();
  await settle();
  expect(content(checkout.render())).toContain("Edited card · ****0042");

  button(payment, "Edit Edited card", true).onClick!();
  const replacing = child(payment, CardEditor);
  replacing.render();
  await settle();
  enter(replacing, "payment-cardNumber", "replacement-test-0066");
  enter(replacing, "payment-cvc", "replacement-cvc");
  await submit(replacing);
  expect(JSON.parse(String(patchCalls()[1].body))).toMatchObject({
    cardNumber: "replacement-test-0066",
    cvc: "replacement-cvc",
  });
  payment.render();
  await settle();
  expect(content(checkout.render())).toContain("Edited card · ****0066");

  button(payment, "Edit Edited card", true).onClick!();
  const cancelling = child(payment, CardEditor);
  cancelling.render();
  await settle();
  enter(cancelling, "payment-cvc", "unsaved replacement");
  button(cancelling, "Cancel card form").onClick!();
  button(payment, "Edit Edited card", true).onClick!();
  const reopened = child(payment, CardEditor);
  reopened.render();
  await settle();
  expect(field(reopened, "input", "payment-cvc").value).toBe("");
  expect(patchCalls()).toHaveLength(2);
});

it("asks before deletion and refreshes the shared card selector after committing", async () => {
  let saved = true;
  const fetch = mockPayments((path, options) => {
    if (path === `${cardPath}?page=0`)
      return goodCardPage(saved ? [card, second] : [second]);
    if (path === `${cardPath}/${card.id}` && options?.method === "DELETE") {
      saved = false;
      return new Response(null, { status: 204 });
    }
  });
  const { payment, checkout } = paymentView();
  checkout.render();
  await settle();
  enter(checkout, "checkout-card", card.id, "select");
  button(payment, `Delete ${card.displayName}`, true).onClick!();
  expect(writes(fetch, `${cardPath}/${card.id}`, "DELETE")).toHaveLength(0);
  expect(content(payment.render())).toContain(
    "Delete First test card (****0042)?",
  );
  button(payment, "Cancel delete").onClick!();
  button(payment, `Delete ${card.displayName}`, true).onClick!();
  await button(payment, "Confirm delete").onClick!();
  payment.render();
  await settle();
  expect(writes(fetch, `${cardPath}/${card.id}`, "DELETE")).toHaveLength(1);
  expect(field(checkout, "select", "checkout-card").value).toBe("");
  expect(content(checkout.render())).not.toContain(card.displayName);
  expect(content(checkout.render())).toContain(second.displayName);
});

it("shows a price and masked card at review and suppresses duplicate confirmations", async () => {
  let resolvePurchase!: (response: Response) => void;
  const purchase = new Promise<Response>((resolve) => {
    resolvePurchase = resolve;
  });
  const fetch = mockPayments((path) => {
    if (path === `${cardPath}?page=0`) return goodCardPage([card]);
    if (path === checkoutPath) return purchase;
  });
  const { checkout, onBalanceUpdated } = paymentView();
  checkout.render();
  await settle();
  selectPurchase(checkout);
  expect(writes(fetch, checkoutPath, "POST")).toHaveLength(0);
  expect(content(checkout.render())).toContain(
    "Buy 500 Botties for $10.00 USD using First test card (****0042)?",
  );
  const confirm = button(checkout, "Confirm purchase").onClick!;
  const active = confirm();
  await confirm();
  expect(button(checkout, "Confirming…").disabled).toBe(true);
  resolvePurchase(Response.json({ creditedBotties: 500, bottiesBalance: 650 }));
  await active;
  const requests = writes(fetch, checkoutPath, "POST");
  expect(requests).toHaveLength(1);
  expect(JSON.parse(String(requests[0].body))).toEqual({
    packageId: "botties-500",
    paymentCardId: card.id,
  });
  expect(onBalanceUpdated).toHaveBeenCalledExactlyOnceWith(account.id, 650);
  expect(content(checkout.render())).toContain("500 Botties credited.");
});

it("clears an unavailable purchase card and reloads the owned cards", async () => {
  let stale = false;
  const fetch = mockPayments((path) => {
    if (path === `${cardPath}?page=0`)
      return goodCardPage(stale ? [second] : [card, second]);
    if (path === checkoutPath) {
      stale = true;
      return problem(404, "payment_card_not_found");
    }
  });
  const { payment, checkout, onBalanceUpdated } = paymentView();
  checkout.render();
  await settle();
  selectPurchase(checkout);
  await button(checkout, "Confirm purchase").onClick!();
  payment.render();
  await settle();
  expect(field(checkout, "select", "checkout-card").value).toBe("");
  expect(content(payment.render())).toContain(
    "The selected payment card is unavailable.",
  );
  expect(content(checkout.render())).toContain(second.displayName);
  expect(
    fetch.mock.calls.filter(([url]) => url === `${cardPath}?page=0`),
  ).toHaveLength(2);
  expect(onBalanceUpdated).not.toHaveBeenCalled();
  expect(fetch.mock.calls.some(([url]) => url === accountPath)).toBe(false);
});

it("keeps confirmation unavailable until a read-only balance refresh succeeds after interruption", async () => {
  let readReady = false;
  const fetch = mockPayments((path) => {
    if (path === `${cardPath}?page=0`) return goodCardPage([card]);
    if (path === checkoutPath)
      return Promise.reject(new TypeError("connection interrupted"));
    if (path === accountPath)
      return readReady
        ? Response.json({ ...account, bottiesBalance: 645 })
        : problem(503, "unavailable");
  });
  const { checkout, onBalanceUpdated } = paymentView();
  checkout.render();
  await settle();
  selectPurchase(checkout);
  await button(checkout, "Confirm purchase").onClick!();
  expect(content(checkout.render())).toContain(
    "The interrupted purchase outcome is uncertain.",
  );
  expect(button(checkout, "Review purchase").disabled).toBe(true);
  const accountReads = () =>
    fetch.mock.calls.filter(([url]) => url === accountPath);
  expect(accountReads()).toHaveLength(1);
  expect(onBalanceUpdated).not.toHaveBeenCalled();

  readReady = true;
  await button(checkout, "Refresh balance").onClick!();
  expect(accountReads()).toHaveLength(2);
  expect(accountReads().every(([, options]) => !options?.method)).toBe(true);
  expect(writes(fetch, checkoutPath, "POST")).toHaveLength(1);
  expect(onBalanceUpdated).toHaveBeenCalledExactlyOnceWith(account.id, 645);
  expect(content(checkout.render())).toContain(
    "The interrupted purchase outcome is uncertain.",
  );
  expect(button(checkout, "Review purchase").disabled).toBe(false);
});

it.each([
  [401, "authentication_required", "onSessionEnded"],
  [403, "access_denied", "onDenied"],
] as const)(
  "uses the inherited access handling after an API rejection (%i)",
  async (status, code, callback) => {
    mockPayments((path) =>
      path === `${cardPath}?page=0` ? problem(status, code) : undefined,
    );
    const views = paymentView();
    views.payment.render();
    await settle();
    expect(views[callback]).toHaveBeenCalledOnce();
  },
);
