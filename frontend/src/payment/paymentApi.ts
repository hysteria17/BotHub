import { ApiError, request, withCsrf, writeError } from "../auth/authApi";

export interface CardSummary {
  id: string;
  displayName: string;
  maskedCardNumber: string;
}

export interface CardDetails extends CardSummary {
  expirationMonth: string;
  expirationYear: string;
}

export interface CardFields {
  displayName: string;
  cardNumber: string;
  expirationMonth: string;
  expirationYear: string;
  cvc: string;
}

interface CardPage {
  items: CardSummary[];
  page: number;
  pageSize: number;
  hasNext: boolean;
}

export interface BottiePackage {
  id: string;
  bottiesAmount: number;
  price: { amountMinor: number; currency: string };
}

interface PurchaseResult {
  creditedBotties: number;
  bottiesBalance: number;
}

const cardsPath = "/payment-cards";

function cardPath(id: string) {
  return `${cardsPath}/${encodeURIComponent(id)}`;
}

function jsonWrite(method: "POST" | "PATCH", body: object) {
  return withCsrf({
    method,
    headers: {
      "Content-Type":
        method === "PATCH"
          ? "application/merge-patch+json"
          : "application/json",
    },
    body: JSON.stringify(body),
  });
}

export function loadCards(page: number, signal: AbortSignal) {
  return request<CardPage>(`${cardsPath}?page=${page}`, { signal });
}

export function loadCard(id: string, signal: AbortSignal) {
  return request<CardDetails>(cardPath(id), { signal });
}

export async function createCard(fields: CardFields) {
  return request<CardDetails>(cardsPath, await jsonWrite("POST", fields));
}

export async function editCard(id: string, fields: Partial<CardFields>) {
  return request<CardDetails>(cardPath(id), await jsonWrite("PATCH", fields));
}

export async function deleteCard(id: string) {
  return request(cardPath(id), await withCsrf({ method: "DELETE" }), true);
}

export function loadPackages(signal: AbortSignal) {
  return request<{ items: BottiePackage[] }>("/bottie-packages", { signal });
}

export async function purchasePackage(
  packageId: string,
  paymentCardId: string,
) {
  return request<PurchaseResult>(
    "/bottie-purchases",
    await jsonWrite("POST", { packageId, paymentCardId }),
  );
}

export function paymentError(error: unknown, fallback: string) {
  if (
    error instanceof ApiError &&
    error.code !== "csrf_failed" &&
    error.status < 500
  ) {
    return error.detail ?? fallback;
  }
  return writeError(error, fallback);
}

export function isUnavailableCard(error: unknown) {
  return error instanceof ApiError && error.code === "payment_card_not_found";
}

export function packagePrice({ price }: BottiePackage) {
  return new Intl.NumberFormat("en-US", {
    style: "currency",
    currency: price.currency,
  }).format(price.amountMinor / 100);
}
