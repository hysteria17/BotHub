export interface BotCard {
  id: string;
  name: string;
  description: string;
}

export interface CatalogBot extends BotCard {
  author: string;
}

export interface CatalogPage {
  items: BotCard[];
  page: number;
  pageSize: number;
  hasNext: boolean;
  q: string;
}

export interface CatalogQuery {
  q: string;
  page: number;
}

export function catalogQuery(search: string): CatalogQuery {
  const parameters = new URLSearchParams(search);
  const rawPage = parameters.get("page") ?? "";
  const page = Number(rawPage);
  return {
    q: parameters.get("q")?.trim() ?? "",
    page: /^[0-9]+$/.test(rawPage) && page <= 2147483647 ? page : 0,
  };
}

export function catalogSearch({ q, page }: CatalogQuery) {
  const parameters = new URLSearchParams();
  if (q) parameters.set("q", q);
  if (page) parameters.set("page", String(page));
  const search = parameters.toString();
  return search ? `?${search}` : "";
}

export function detailPath(id: string) {
  return `/catalog/bots/${encodeURIComponent(id)}`;
}
