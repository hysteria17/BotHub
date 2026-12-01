import { isValidElement, type ReactElement, type ReactNode } from "react";
import { renderToStaticMarkup } from "react-dom/server";
import { afterEach, expect, it, vi } from "vitest";
import { HookRender } from "../test/HookRender";
import { App } from "../app/App";
import { ProtectedContent, ProtectedPage } from "../auth/ProtectedPage";
import { BotForm } from "./BotForm";
import { BotManagement } from "./BotManagement";
import type { ManagedBot } from "./botApi";

type Props = {
  children?: ReactNode;
  disabled?: boolean;
  name?: string;
  onClick?: () => void;
  onChange?: (event: { target: { value?: string; checked?: boolean } }) => void;
  onSubmit?: (event: { preventDefault: () => void }) => void;
  value?: string;
  "aria-invalid"?: boolean;
};
const bot: ManagedBot = {
  id: "9007199254740994",
  ownerId: "1",
  name: "Example bot",
  type: "Professional",
  published: false,
  description: "<script>example</script>",
  metaPrompt: "Example prompt",
  greetingMessage: "Hello",
};
const callbacks = { onDenied: vi.fn(), onSessionEnded: vi.fn() };
const api = "/api/v1";
const bots = `${api}/bots`;
const csrf = `${api}/auth/csrf-token`;

function elements(node: ReactNode): ReactElement<Props>[] {
  if (Array.isArray(node)) {
    return node.flatMap(elements);
  }
  return isValidElement<Props>(node)
    ? [node, ...elements(node.props.children)]
    : [];
}

function button(tree: ReactNode, name: string) {
  const element = elements(tree).find(
    ({ type, props }) => type === "button" && props.children === name,
  );
  expect(element, name).toBeDefined();
  return element!.props;
}

function field(tree: ReactNode, name: string) {
  const element = elements(tree).find(({ props }) => props.name === name);
  expect(element, name).toBeDefined();
  return element!.props;
}

function form(tree: ReactNode) {
  return elements(tree).find(({ type }) => type === "form")!.props;
}

function submit(tree: ReactNode) {
  form(tree).onSubmit!({ preventDefault() {} });
}

function text(tree: ReactNode) {
  return elements(tree).flatMap(({ props }) =>
    typeof props.children === "string" ? [props.children] : [],
  );
}

function settle() {
  return new Promise<void>((resolve) => setTimeout(resolve, 0));
}

function pendingResponse() {
  let resolve!: (response: Response) => void;
  const promise = new Promise<Response>((complete) => {
    resolve = complete;
  });
  return { promise, resolve };
}

function installFetch(...responses: (Response | Promise<Response>)[]) {
  const fetchMock = vi.fn<typeof fetch>();
  for (const response of responses) {
    fetchMock.mockImplementationOnce(async () => response);
  }
  vi.stubGlobal("fetch", fetchMock);
  return fetchMock;
}

function page(items: ManagedBot[], page = 0, hasNext = false) {
  return Response.json({ items, page, pageSize: 25, hasNext });
}

function token(value = "csrf") {
  return Response.json({ token: value });
}

function problem(status: number, code: string, errors: unknown[] = []) {
  return Response.json({ code, errors }, { status });
}

function managedView() {
  return new HookRender(() => BotManagement(callbacks));
}

function formView(view: HookRender) {
  return new HookRender(() => {
    const element = elements(view.render()).find(
      ({ type }) => type === BotForm,
    )!;
    return BotForm(element.props as unknown as Parameters<typeof BotForm>[0]);
  });
}

afterEach(() => {
  vi.clearAllMocks();
  vi.unstubAllGlobals();
});

it.each([
  {
    isAdmin: false,
    search: "",
    title: "My Bots",
    link: "",
    listQuery: "page=0&scope=mine",
  },
  {
    isAdmin: false,
    search: "?view=all",
    title: "My Bots",
    link: "",
    listQuery: "page=0&scope=mine",
  },
  {
    isAdmin: true,
    search: "",
    title: "My Bots",
    link: 'href="/bots?view=all">All bots',
    listQuery: "page=0&scope=mine",
  },
  {
    isAdmin: true,
    search: "?view=all",
    title: "All bots",
    link: 'href="/bots">My Bots',
    listQuery: "page=0",
  },
])(
  "opens $title for isAdmin=$isAdmin and search=$search",
  async ({ isAdmin, search, title, link, listQuery }) => {
    const fetchMock = installFetch(
      Response.json({
        id: "1",
        username: "Synthetic",
        isAdmin,
        bottiesBalance: 150,
      }),
      page([bot]),
    );
    const app = new HookRender(() => App({ pathname: "/bots", search }));
    const pageView = new HookRender(() => {
      const route = elements(app.render()).find(
        ({ type }) => type === ProtectedPage,
      )!;
      return ProtectedPage(
        route.props as unknown as Parameters<typeof ProtectedPage>[0],
      );
    });
    function content() {
      const element = elements(pageView.render()).find(
        ({ type }) => type === ProtectedContent,
      )!;
      return ProtectedContent(
        element.props as unknown as Parameters<typeof ProtectedContent>[0],
      );
    }
    expect(text(content())).toContain("Checking sign-in status…");
    await settle();
    expect(text(pageView.render())).toContain(title);
    const signedIn = content() as ReactElement;
    const rendered = new HookRender(() => {
      const component = signedIn.type as (props: unknown) => ReactNode;
      return component(signedIn.props);
    }).render();
    const management = elements(rendered).find(
      ({ type }) => type === BotManagement,
    )!;
    const view = new HookRender(() =>
      BotManagement(
        management.props as unknown as Parameters<typeof BotManagement>[0],
      ),
    );
    const toolbar = renderToStaticMarkup(view.render());
    if (isAdmin) {
      expect(toolbar).toContain('aria-label="Bot ownership"');
      expect(toolbar).toContain(link);
      expect(toolbar).toContain(
        `href="${search ? "/bots?view=all" : "/bots"}" aria-current="page"`,
      );
    } else {
      expect(toolbar).not.toContain('aria-label="Bot ownership"');
    }
    await settle();
    expect(text(view.render())).toContain(bot.name);
    expect(fetchMock.mock.calls.map(([url]) => url)).toEqual([
      `${api}/users/me`,
      `${bots}?${listQuery}`,
    ]);
  },
);

it("redirects an expired direct visit and displays the denied state for a blocked account", async () => {
  const replace = vi.fn();
  vi.stubGlobal("window", { location: { replace } });
  installFetch(
    problem(401, "authentication_required"),
    problem(403, "access_denied"),
  );
  const expired = new HookRender(() => App({ pathname: "/bots" }));
  expired.render();
  await settle();
  expect(replace).toHaveBeenCalledWith("/sign-in");
  const blocked = new HookRender(() => App({ pathname: "/bots" }));
  blocked.render();
  await settle();
  const route = elements(blocked.render()).find(
    ({ type }) => type === ProtectedPage,
  )!;
  const blockedPage = new HookRender(() =>
    ProtectedPage(
      route.props as unknown as Parameters<typeof ProtectedPage>[0],
    ),
  );
  const content = elements(blockedPage.render()).find(
    ({ type }) => type === ProtectedContent,
  )!;
  expect(
    text(
      ProtectedContent(
        content.props as unknown as Parameters<typeof ProtectedContent>[0],
      ),
    ),
  ).toContain("Access is denied.");
});

it("paginates, shows text details and confirms a single deletion before refreshing the previous page", async () => {
  const last = { ...bot, id: "2", name: "Last bot", published: true };
  const deletion = pendingResponse();
  const fetchMock = installFetch(
    page([bot], 0, true),
    page([last], 1),
    Response.json(last),
    token(),
    deletion.promise,
    page([], 1),
    page([bot]),
  );
  const view = managedView();
  expect(text(view.render())).toContain("Loading bots…");
  await settle();
  expect(button(view.render(), "Previous").disabled).toBe(true);
  expect(text(view.render())).toContain("Unpublished");
  button(view.render(), "Next").onClick!();
  view.render();
  await settle();
  expect(button(view.render(), "Next").disabled).toBe(true);
  expect(text(view.render())).toContain("Published");

  button(view.render(), last.name).onClick!();
  expect(text(view.render())).toContain("Loading bot…");
  await settle();
  const markup = renderToStaticMarkup(view.render());
  expect(markup).toContain("&lt;script&gt;example&lt;/script&gt;");
  expect(markup).toContain("Example prompt");
  button(view.render(), "Delete bot").onClick!();
  expect(text(view.render())).toContain("Permanently delete this bot?");
  button(view.render(), "Cancel").onClick!();
  expect(fetchMock).toHaveBeenCalledTimes(3);

  button(view.render(), "Delete bot").onClick!();
  const confirm = button(view.render(), "Permanently delete").onClick!;
  confirm();
  confirm();
  expect(button(view.render(), "Deleting…").disabled).toBe(true);
  deletion.resolve(new Response(null, { status: 204 }));
  await settle();
  expect(text(view.render())).toContain("Bot deleted.");
  await settle();
  expect(button(view.render(), bot.name)).toBeDefined();
  expect(button(view.render(), "Previous").disabled).toBe(true);
  expect(fetchMock.mock.calls.map(([url]) => url)).toEqual([
    `${bots}?page=0&scope=mine`,
    `${bots}?page=1&scope=mine`,
    `${bots}/2`,
    csrf,
    `${bots}/2`,
    `${bots}?page=1&scope=mine`,
    `${bots}?page=0&scope=mine`,
  ]);
  expect(fetchMock.mock.calls[4][1]).toMatchObject({
    method: "DELETE",
    headers: { "X-CSRF-TOKEN": "csrf" },
  });
});

it.each(["", "Welcome!"])(
  "creates a bot with greeting input %j",
  async (greeting) => {
    const response = { ...bot, greetingMessage: greeting || null };
    const save = pendingResponse();
    const fetchMock = installFetch(
      page([]),
      token(),
      save.promise,
      page([response]),
    );
    const view = managedView();
    view.render();
    await settle();
    expect(text(view.render())).toContain("No bots on this page.");
    button(view.render(), "Create bot").onClick!();
    const form = formView(view);
    for (const [name, value] of Object.entries({
      name: bot.name,
      description: bot.description,
      metaPrompt: bot.metaPrompt,
      type: bot.type,
      greetingMessage: greeting,
    })) {
      field(form.render(), name).onChange!({ target: { value } });
    }
    expect(
      elements(form.render()).some(({ props }) => props.name === "published"),
    ).toBe(false);
    const draft = form.render();
    submit(draft);
    submit(draft);
    expect(button(form.render(), "Saving…").disabled).toBe(true);
    await settle();
    expect(fetchMock).toHaveBeenCalledTimes(3);
    const [url, options] = fetchMock.mock.calls[2];
    expect(url).toBe(bots);
    expect(options).toMatchObject({
      method: "POST",
      headers: { "Content-Type": "application/json" },
    });
    expect(JSON.parse(String(options?.body))).toEqual({
      name: bot.name,
      description: bot.description,
      metaPrompt: bot.metaPrompt,
      type: bot.type,
      ...(greeting ? { greetingMessage: greeting } : {}),
    });
    save.resolve(Response.json(response));
    await settle();
    expect(text(view.render())).toContain("Bot saved.");
    expect(text(view.render())).toContain(greeting || "None");
    await settle();
    expect(fetchMock.mock.calls[3][0]).toBe(`${bots}?page=0&scope=mine`);
  },
);

it("patches only changed fields, clears a greeting and can unpublish again", async () => {
  const published = {
    ...bot,
    name: "Renamed",
    published: true,
    greetingMessage: null,
  };
  const unpublished = { ...published, published: false };
  const fetchMock = installFetch(
    page([bot]),
    Response.json(bot),
    token(),
    Response.json(published),
    page([published]),
    token(),
    Response.json(unpublished),
    page([unpublished]),
  );
  const view = managedView();
  view.render();
  await settle();
  button(view.render(), bot.name).onClick!();
  view.render();
  await settle();
  button(view.render(), "Edit bot").onClick!();
  let editor = formView(view);
  field(editor.render(), "name").onChange!({ target: { value: "Renamed" } });
  field(editor.render(), "greetingMessage").onChange!({
    target: { value: "" },
  });
  field(editor.render(), "published").onChange!({ target: { checked: true } });
  submit(editor.render());
  await settle();
  expect(text(view.render())).toContain("Published");
  await settle();
  const [url, options] = fetchMock.mock.calls[3];
  expect(url).toBe(`${bots}/${bot.id}`);
  expect(options).toMatchObject({
    method: "PATCH",
    headers: { "Content-Type": "application/merge-patch+json" },
  });
  expect(JSON.parse(String(options?.body))).toEqual({
    name: "Renamed",
    published: true,
    greetingMessage: null,
  });

  button(view.render(), "Edit bot").onClick!();
  editor = formView(view);
  field(editor.render(), "published").onChange!({ target: { checked: false } });
  submit(editor.render());
  await settle();
  expect(text(view.render())).toContain("Unpublished");
  expect(JSON.parse(String(fetchMock.mock.calls[6][1]?.body))).toEqual({
    published: false,
  });
});

it("keeps drafts through field errors, duplicate names and an explicit retry with fresh CSRF", async () => {
  const fetchMock = installFetch(
    page([]),
    token(),
    problem(422, "validation_failed", [
      {
        location: "body",
        pointer: "/metaPrompt",
        code: "too_long",
        message: "Use a shorter prompt.",
      },
    ]),
    token(),
    problem(409, "bot_name_already_exists"),
    token("stale"),
    problem(403, "csrf_failed"),
    token("fresh"),
    Response.json(bot),
    page([bot]),
  );
  const view = managedView();
  view.render();
  await settle();
  button(view.render(), "Create bot").onClick!();
  const editor = formView(view);
  field(editor.render(), "name").onChange!({ target: { value: bot.name } });
  field(editor.render(), "metaPrompt").onChange!({
    target: { value: "Draft prompt" },
  });
  submit(editor.render());
  await settle();
  expect(field(editor.render(), "metaPrompt")).toMatchObject({
    value: "Draft prompt",
    "aria-invalid": true,
  });
  expect(text(editor.render())).toContain("Use a shorter prompt.");

  submit(editor.render());
  await settle();
  expect(field(editor.render(), "name")).toMatchObject({
    value: bot.name,
    "aria-invalid": true,
  });
  expect(text(editor.render())).toContain(
    "A bot with this name already exists.",
  );

  submit(editor.render());
  await settle();
  expect(text(editor.render())).toContain(
    "The security token expired. Try again.",
  );
  expect(fetchMock).toHaveBeenCalledTimes(7);
  expect(field(editor.render(), "metaPrompt").value).toBe("Draft prompt");
  submit(editor.render());
  await settle();
  expect(text(view.render())).toContain("Bot saved.");
  expect(fetchMock.mock.calls[7][0]).toBe(csrf);
  expect(fetchMock.mock.calls[8][1]?.headers).toMatchObject({
    "X-CSRF-TOKEN": "fresh",
  });
});

it("retries failed reads and reports a bot that is no longer available", async () => {
  const fetchMock = installFetch(
    problem(500, "internal_error"),
    page([bot]),
    problem(500, "internal_error"),
    problem(404, "bot_not_found"),
    page([]),
  );
  const view = managedView();
  view.render();
  await settle();
  expect(text(view.render())).toContain("Could not load bots.");
  button(view.render(), "Try again").onClick!();
  view.render();
  await settle();
  button(view.render(), bot.name).onClick!();
  view.render();
  await settle();
  expect(text(view.render())).toContain("Could not load the bot.");
  button(view.render(), "Try again").onClick!();
  view.render();
  await settle();
  expect(text(view.render())).toContain("This bot is unavailable.");
  button(view.render(), "Back to bots").onClick!();
  view.render();
  await settle();
  expect(text(view.render())).toContain("No bots on this page.");
  expect(fetchMock).toHaveBeenCalledTimes(5);
});
