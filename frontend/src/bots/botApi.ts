import { request, withCsrf } from "../auth/authApi";

export interface BotSummary {
  id: string;
  ownerId: string;
  name: string;
  type: "Entertainment" | "Professional";
  published: boolean;
}

export interface ManagedBot extends BotSummary {
  description: string;
  metaPrompt: string;
  greetingMessage: string | null;
}

export interface BotPage {
  items: BotSummary[];
  page: number;
  pageSize: number;
  hasNext: boolean;
}

export type BotCreate = Pick<
  ManagedBot,
  "name" | "description" | "metaPrompt" | "type"
> & {
  greetingMessage?: string;
};
export type BotPatch = Partial<Omit<ManagedBot, "id" | "ownerId">>;

export function listBots(page: number, allBots: boolean, signal: AbortSignal) {
  const query = new URLSearchParams({ page: String(page) });
  if (!allBots) query.set("scope", "mine");
  return request<BotPage>(`/bots?${query}`, { signal });
}

export function getBot(id: string, signal: AbortSignal) {
  return request<ManagedBot>(`/bots/${id}`, { signal });
}

export function saveBot(id: undefined, changes: BotCreate): Promise<ManagedBot>;
export function saveBot(id: string, changes: BotPatch): Promise<ManagedBot>;
export async function saveBot(
  id: string | undefined,
  changes: BotCreate | BotPatch,
) {
  return request<ManagedBot>(
    id === undefined ? "/bots" : `/bots/${id}`,
    await withCsrf({
      method: id === undefined ? "POST" : "PATCH",
      headers: {
        "Content-Type":
          id === undefined
            ? "application/json"
            : "application/merge-patch+json",
      },
      body: JSON.stringify(changes),
    }),
  );
}

export async function deleteBot(id: string) {
  return request(`/bots/${id}`, await withCsrf({ method: "DELETE" }), true);
}
