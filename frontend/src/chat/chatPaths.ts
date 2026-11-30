export const chatRoute = /^\/catalog\/bots\/([^/]+)\/chat$/;

export function chatPath(id: string) {
  return `/catalog/bots/${encodeURIComponent(id)}/chat`;
}

export function chatReturnPath(search: string) {
  const next = new URLSearchParams(search).get("next");
  const match = next && chatRoute.exec(next);
  return match && /^[1-9][0-9]{0,18}$/.test(match[1]) ? next : undefined;
}
