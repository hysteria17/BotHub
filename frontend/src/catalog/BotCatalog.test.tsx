import { isValidElement, type ReactElement, type ReactNode } from "react";
import { renderToStaticMarkup } from "react-dom/server";
import { afterEach, expect, it, vi } from "vitest";
import { HookRender } from "../test/HookRender";
import { BotCatalog } from "./BotCatalog";
import { BotDetail } from "./BotDetail";

type Props = {
  children?: ReactNode;
  disabled?: boolean;
  href?: string;
  onClick?: () => void;
  onChange?: (event: { target: { value: string } }) => void;
  onSubmit?: (event: { preventDefault: () => void }) => void;
};
const card = {
  id: "9007199254740994",
  name: "<Study & Plan>",
  description: "<script>Public description</script>",
};
const endpoint = "/api/v1/catalog/bots";

function elements(node: ReactNode): ReactElement<Props>[] {
  if (Array.isArray(node)) return node.flatMap(elements);
  return isValidElement<Props>(node)
    ? [node, ...elements(node.props.children)]
    : [];
}

function button(tree: ReactNode, name: string) {
  const control = elements(tree).find(
    ({ type, props }) => type === "button" && props.children === name,
  );
  expect(control, name).toBeDefined();
  return control!.props;
}

function page(items = [card], page = 0, hasNext = false) {
  return Response.json({ items, page, pageSize: 25, hasNext });
}

function installFetch(...responses: (Response | Promise<Response>)[]) {
  const fetchMock = vi.fn<typeof fetch>();
  for (const response of responses) {
    fetchMock.mockImplementationOnce(async () => response);
  }
  vi.stubGlobal("fetch", fetchMock);
  return fetchMock;
}

function installLocation(initialSearch = "") {
  const location = { search: initialSearch };
  const history = {
    pushState: vi.fn((_data: null, _title: string, url: string) => {
      location.search = new URL(url, "http://localhost").search;
    }),
  };
  const navigation = Object.assign(new EventTarget(), { location, history });
  vi.stubGlobal("window", navigation);
  return navigation;
}

function searchForm(view: HookRender) {
  return new HookRender(() => {
    const form = elements(view.render()).find(
      ({ type }) => typeof type === "function",
    )!;
    const Component = form.type as (props: Props) => ReactNode;
    return Component(form.props);
  });
}

function settle() {
  return new Promise<void>((resolve) => setTimeout(resolve, 0));
}

afterEach(() => vi.unstubAllGlobals());

it("loads the anonymous catalog and renders linked card content as text", async () => {
  installLocation();
  const fetchMock = installFetch(page());
  const view = new HookRender(() => BotCatalog({ search: "" }));
  expect(
    elements(view.render()).some(
      ({ props }) => props.children === "Loading bots…",
    ),
  ).toBe(true);
  await settle();

  const tree = elements(view.render());
  const cards = tree.find(({ type }) => type === "ul");
  const markup = renderToStaticMarkup(cards);
  expect(markup).toContain(`href="/catalog/bots/${card.id}"`);
  expect(markup).toContain("&lt;Study &amp; Plan&gt;");
  expect(markup).toContain("&lt;script&gt;Public description&lt;/script&gt;");
  expect(fetchMock.mock.calls.map(([url]) => url)).toEqual([endpoint]);
});

it("restores URL state, resets changed and cleared searches, and keeps search across pages", async () => {
  const location = installLocation("?q=old&page=3");
  const fetchMock = installFetch(
    page([card], 3, true),
    page([card], 0, true),
    page([], 1),
    page([]),
    page([], 1),
  );
  const view = new HookRender(() => BotCatalog({ search: "?q=old&page=3" }));
  view.render();
  await settle();

  const form = searchForm(view);
  elements(form.render()).find(({ type }) => type === "input")!.props.onChange!(
    {
      target: { value: " new & test " },
    },
  );
  elements(form.render()).find(({ type }) => type === "form")!.props.onSubmit!({
    preventDefault() {},
  });
  view.render();
  await settle();
  expect(location.location.search).toBe("?q=new+%26+test");
  let tree = view.render();
  expect(button(tree, "Previous").disabled).toBe(true);
  expect(button(tree, "Next").disabled).toBe(false);

  button(tree, "Next").onClick!();
  view.render();
  await settle();
  expect(location.location.search).toBe("?q=new+%26+test&page=1");
  tree = view.render();
  expect(button(tree, "Previous").disabled).toBe(false);
  expect(button(tree, "Next").disabled).toBe(true);

  button(searchForm(view).render(), "Clear").onClick!();
  view.render();
  await settle();
  expect(location.location.search).toBe("");
  expect(
    elements(view.render()).some(
      ({ props }) => props.children === "No bots have been published yet.",
    ),
  ).toBe(true);

  location.location.search = "?q=new+%26+test&page=1";
  location.dispatchEvent(new Event("popstate"));
  view.render();
  await settle();
  expect(button(view.render(), "Previous").disabled).toBe(false);
  expect(fetchMock.mock.calls.map(([url]) => url)).toEqual([
    `${endpoint}?q=old&page=3`,
    `${endpoint}?q=new+%26+test`,
    `${endpoint}?q=new+%26+test&page=1`,
    endpoint,
    `${endpoint}?q=new+%26+test&page=1`,
  ]);
});

it("retries a failed search and ignores a superseded response", async () => {
  const location = installLocation();
  let resolveOld!: (response: Response) => void;
  const old = new Promise<Response>((resolve) => {
    resolveOld = resolve;
  });
  const fetchMock = installFetch(
    old,
    Response.json({}, { status: 500 }),
    page([]),
  );
  const view = new HookRender(() => BotCatalog({ search: "" }));
  view.render();

  location.location.search = "?q=new";
  location.dispatchEvent(new Event("popstate"));
  view.render();
  expect(fetchMock.mock.calls[0]![1]?.signal?.aborted).toBe(true);
  await settle();
  let tree = view.render();
  expect(
    elements(tree).some(
      ({ props }) => props.children === "Could not load the bot catalog.",
    ),
  ).toBe(true);
  button(tree, "Try again").onClick!();
  view.render();
  await settle();
  resolveOld(page());
  await settle();
  tree = view.render();
  expect(
    elements(tree).some(
      ({ props }) => props.children === "No bots match your search.",
    ),
  ).toBe(true);
  expect(elements(tree).some(({ type }) => type === "ul")).toBe(false);
});

it("loads direct bot details and leaves the visitor in place on Start chat", async () => {
  const location = installLocation();
  const fetchMock = installFetch(
    Response.json({ ...card, author: "<Synthetic author>" }),
  );
  const view = new HookRender(() => BotDetail({ botId: card.id }));
  view.render();
  await settle();

  const tree = view.render();
  const markup = renderToStaticMarkup(tree);
  expect(markup).toContain("&lt;Study &amp; Plan&gt;");
  expect(markup).toContain("By &lt;Synthetic author&gt;");
  expect(markup).toContain("&lt;script&gt;Public description&lt;/script&gt;");
  expect(markup).toContain('href="/"');
  const startChat = button(tree, "Start chat");
  expect(startChat.disabled).toBeFalsy();
  startChat.onClick?.();
  expect(location.history.pushState).not.toHaveBeenCalled();
  expect(fetchMock.mock.calls.map(([url]) => url)).toEqual([
    `${endpoint}/${card.id}`,
  ]);
});

it("shows the unavailable state for a missing bot", async () => {
  installFetch(Response.json({ code: "bot_not_found" }, { status: 404 }));
  const view = new HookRender(() => BotDetail({ botId: "42" }));
  view.render();
  await settle();

  const markup = renderToStaticMarkup(view.render());
  expect(markup).toContain("This bot is unavailable.");
  expect(markup).toContain("Back to catalog");
  expect(markup).not.toContain("Start chat");
});
