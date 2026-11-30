import { isValidElement, type ReactElement, type ReactNode } from "react";
import { renderToStaticMarkup } from "react-dom/server";
import { afterEach, expect, it, vi } from "vitest";
import { HookRender } from "../test/HookRender";
import { App } from "../app/App";
import { SignInForm } from "../auth/SignInForm";
import { ChatPage } from "./ChatPage";
import type { ChatMessage } from "./chatApi";

type Props = {
  children?: ReactNode;
  disabled?: boolean;
  value?: string;
  onClick?: () => void;
  onChange?: (event: { target: { value: string } }) => void;
  onSubmit?: (event: { preventDefault: () => void }) => void;
};

const botId = "9007199254740994";
const route = `/catalog/bots/${botId}/chat`;
const account = {
  id: "12",
  username: "Test user",
  isAdmin: false,
  bottiesBalance: 150,
};
const bot = {
  id: botId,
  name: "Study assistant",
  description: "",
  author: "Test",
};
const endpoint = `/api/v1/bots/${botId}/conversations/current`;
const model = {
  id: "9007199254741001",
  name: "local:one",
  requestCostBotties: 5,
};
const another = {
  id: "9007199254741002",
  name: "local:two",
  requestCostBotties: 0,
};

function elements(node: ReactNode): ReactElement<Props>[] {
  if (Array.isArray(node)) return node.flatMap(elements);
  return isValidElement<Props>(node)
    ? [node, ...elements(node.props.children)]
    : [];
}

function control(tree: ReactNode, type: string, label?: string) {
  const element = elements(tree).find(
    (entry) =>
      entry.type === type && (!label || entry.props.children === label),
  );
  expect(element, label ?? type).toBeDefined();
  return element!.props;
}

function page<T>(items: T[], page = 0, hasNext = false) {
  return { items, page, hasNext, pageSize: 25 };
}

function conversation(modelId: string | null) {
  return { id: "1", botId, modelId };
}

function history(
  items: ChatMessage[] = [],
  modelId?: string | null,
  index = 0,
  hasNext = false,
) {
  return Response.json({
    conversation: modelId === undefined ? null : conversation(modelId),
    messages: page(items, index, hasNext),
  });
}

function message(
  id: string,
  content: string,
  replyModel?: typeof model,
): ChatMessage {
  return {
    id,
    content,
    role: replyModel ? "assistant" : "user",
    modelId: replyModel?.id ?? null,
    modelName: replyModel?.name ?? null,
    createdAt: "2026-01-01T00:00:00Z",
  };
}

function problem(status: number, code: string) {
  return Response.json({ code }, { status });
}

function fetchChat({
  readAccount = () => Response.json(account),
  readHistory = () => history(),
  readModels = () => Response.json(page([model])),
  send = async () => Response.error(),
}: {
  readAccount?: () => Response;
  readHistory?: (page: number) => Response;
  readModels?: (page: number) => Response;
  send?: (options?: RequestInit) => Promise<Response>;
} = {}) {
  let csrf = 0;
  const mock = vi.fn<typeof fetch>(async (url, options) => {
    if (url === "/api/v1/users/me") return readAccount();
    if (url === `/api/v1/catalog/bots/${botId}`) return Response.json(bot);
    if (url === "/api/v1/auth/csrf-token")
      return Response.json({ token: `csrf-${++csrf}` });
    if (url === `${endpoint}/messages` && options?.method === "POST")
      return send(options);
    if (String(url).startsWith(`${endpoint}?page=`)) {
      return readHistory(Number(String(url).split("=").at(-1)));
    }
    if (String(url).startsWith("/api/v1/chat-models?page=")) {
      return readModels(Number(String(url).split("=").at(-1)));
    }
    throw new Error(`Unexpected request ${url}`);
  });
  vi.stubGlobal("fetch", mock);
  return mock;
}

function sessionView() {
  const app = new HookRender(() => App({ pathname: route }));
  return new HookRender(() => {
    const element = elements(app.render()).find(
      ({ type }) => type === ChatPage,
    )!;
    return ChatPage(element.props as unknown as Parameters<typeof ChatPage>[0]);
  });
}

function chatView() {
  const session = sessionView();
  return {
    session,
    body: new HookRender(() => {
      const child = session.render() as ReactElement;
      const component = child.type as (props: unknown) => ReactNode;
      return component(child.props);
    }),
  };
}

function settle() {
  return new Promise<void>((resolve) => setTimeout(resolve, 0));
}

async function readyChat() {
  const { session, body } = chatView();
  expect(renderToStaticMarkup(session.render())).toContain(
    "Checking sign-in status",
  );
  await settle();
  expect(renderToStaticMarkup(body.render())).toContain("Loading chat");
  await settle();
  return body;
}

function enter(view: HookRender, content: string, selected?: string) {
  if (selected) {
    control(view.render(), "select").onChange!({ target: { value: selected } });
  }
  control(view.render(), "textarea").onChange!({ target: { value: content } });
}

function submit(view: HookRender) {
  return control(view.render(), "form").onSubmit!({ preventDefault() {} });
}

afterEach(() => vi.unstubAllGlobals());

it("redirects an anonymous direct chat to sign-in and keeps the return path", async () => {
  const replace = vi.fn();
  vi.stubGlobal("window", { location: { replace } });
  vi.stubGlobal(
    "fetch",
    vi.fn(async () => problem(401, "authentication_required")),
  );
  const view = sessionView();
  view.render();
  await settle();
  const next = new URLSearchParams({ next: route });
  expect(replace).toHaveBeenCalledExactlyOnceWith(`/sign-in?${next}`);
  function signIn(search: string) {
    const app = new HookRender(() => App({ pathname: "/sign-in", search }));
    const element = elements(app.render()).find(
      ({ type }) => type === SignInForm,
    )!;
    return new HookRender(() =>
      SignInForm(element.props as Parameters<typeof SignInForm>[0]),
    ).render();
  }
  expect(renderToStaticMarkup(signIn(String(next)))).toContain(
    `href="/register?${next}"`,
  );
  expect(
    renderToStaticMarkup(signIn("?next=https%3A%2F%2Fexample.test")),
  ).toContain('href="/register"');
});

it("denies a blocked account before loading chat data", async () => {
  const fetchMock = vi.fn(async () => problem(403, "access_denied"));
  vi.stubGlobal("fetch", fetchMock);
  const view = sessionView();
  view.render();
  await settle();
  expect(renderToStaticMarkup(view.render())).toContain("Access is denied");
  expect(fetchMock).toHaveBeenCalledTimes(1);
});

it("restores all pages and the saved selection, and sends a model switch", async () => {
  const first = message("9007199254740996", "Earlier question");
  const second = {
    ...message("9007199254740997", "<script>plain text</script>", model),
    modelId: null,
  };
  const send = vi.fn(async () =>
    Response.json({
      conversation: conversation(another.id),
      userMessage: message("9007199254740998", "  follow-up\n"),
      assistantMessage: message("9007199254740999", "New reply", another),
      chargedBotties: 0,
      bottiesBalance: 140,
    }),
  );
  const fetchMock = fetchChat({
    readHistory: (index) =>
      index === 0
        ? history([first], model.id, 0, true)
        : history([second], model.id, 1),
    readModels: (index) =>
      Response.json(index === 0 ? page([model], 0, true) : page([another], 1)),
    send,
  });
  const view = await readyChat();
  const tree = view.render();
  const markup = renderToStaticMarkup(tree);
  expect(markup.indexOf("Earlier question")).toBeLessThan(
    markup.indexOf("plain text"),
  );
  expect(markup).toContain("&lt;script&gt;plain text&lt;/script&gt;");
  expect(markup).toContain("<strong>local:one</strong>");
  expect(markup).toContain("Bottie balance: 150");
  expect(markup).toContain("local:one (5 Botties)");
  expect(markup).toContain("local:two (0 Botties)");
  expect(control(tree, "select").value).toBe(model.id);
  expect(fetchMock.mock.calls.map(([url]) => url)).toContain(
    "/api/v1/chat-models?page=1",
  );
  expect(fetchMock.mock.calls.map(([url]) => url)).toContain(
    `${endpoint}?page=1`,
  );
  enter(view, "  follow-up\n", another.id);
  await submit(view);
  expect(send).toHaveBeenCalledWith(
    expect.objectContaining({
      headers: { "Content-Type": "application/json", "X-CSRF-TOKEN": "csrf-1" },
      body: JSON.stringify({ content: "  follow-up\n", modelId: another.id }),
    }),
  );
  const completed = renderToStaticMarkup(view.render());
  expect(completed).toContain("New reply");
  expect(completed).toContain("Bottie balance: 140");
  expect(control(view.render(), "textarea").value).toBe("");
});

it("requires a model for a new chat and prevents duplicate local submissions while pending", async () => {
  let complete!: (value: Response) => void;
  const reply = new Promise<Response>((resolve) => {
    complete = resolve;
  });
  const send = vi.fn(() => reply);
  fetchChat({ send });
  const view = await readyChat();
  expect(renderToStaticMarkup(view.render())).toContain("No messages yet.");
  enter(view, "Hello");
  expect(control(view.render(), "button", "Send").disabled).toBe(true);
  enter(view, "Hello", model.id);
  const pending = submit(view);
  await settle();
  expect(control(view.render(), "button", "Waiting for reply…").disabled).toBe(
    true,
  );
  submit(view);
  expect(send).toHaveBeenCalledTimes(1);
  complete(
    Response.json({
      conversation: conversation(model.id),
      userMessage: message("1", "Hello"),
      assistantMessage: message("2", "World", model),
      chargedBotties: 5,
      bottiesBalance: 145,
    }),
  );
  await pending;
  expect(renderToStaticMarkup(view.render())).toContain("World");
});

it.each([
  {
    status: 504,
    code: "model_provider_timeout",
    feedback: "within 60 seconds",
    draft: "",
  },
  {
    status: 409,
    code: "chat_send_in_progress",
    feedback: "still in progress",
    draft: "Hello",
  },
  { status: 0, code: "", feedback: "Could not confirm", draft: "Hello" },
])(
  "reloads history after $feedback without automatically resending",
  async ({ status, code, feedback, draft }) => {
    let reads = 0;
    let accountReads = 0;
    const send = vi.fn(async () => {
      if (status === 0) throw new TypeError("network lost");
      return problem(status, code);
    });
    fetchChat({
      readAccount: () =>
        Response.json({ ...account, bottiesBalance: 150 - 5 * accountReads++ }),
      readHistory: () =>
        ++reads === 1
          ? history()
          : history([message("1", "Saved user text")], model.id),
      send,
    });
    const view = await readyChat();
    enter(view, "Hello", model.id);
    await submit(view);
    expect(renderToStaticMarkup(view.render())).toContain("Loading chat");
    await settle();
    expect(renderToStaticMarkup(view.render())).toContain(feedback);
    expect(renderToStaticMarkup(view.render())).toContain("Saved user text");
    expect(renderToStaticMarkup(view.render())).toContain(
      "Bottie balance: 145",
    );
    expect(control(view.render(), "textarea").value).toBe(draft);
    expect(reads).toBe(2);
    control(view.render(), "button", "Refresh chat").onClick!();
    view.render();
    await settle();
    expect(reads).toBe(3);
    expect(accountReads).toBe(3);
    expect(renderToStaticMarkup(view.render())).toContain(
      "Bottie balance: 140",
    );
    expect(send).toHaveBeenCalledTimes(1);
  },
);

it("keeps the draft after insufficient funds and lets the user choose a free model", async () => {
  let accountReads = 0;
  const send = vi.fn(async () => problem(409, "insufficient_botties"));
  const fetchMock = fetchChat({
    readAccount: () =>
      Response.json({
        ...account,
        bottiesBalance: accountReads++ === 0 ? 150 : 0,
      }),
    readModels: () => Response.json(page([model, another])),
    send,
  });
  const view = await readyChat();
  enter(view, "Keep this", model.id);
  await submit(view);
  view.render();
  await settle();
  const recovered = renderToStaticMarkup(view.render());
  expect(recovered).toContain("There are not enough Botties");
  expect(recovered).toContain("Bottie balance: 0");
  expect(control(view.render(), "textarea").value).toBe("Keep this");
  control(view.render(), "select").onChange!({ target: { value: another.id } });
  expect(control(view.render(), "button", "Send").disabled).toBe(false);
  expect(
    fetchMock.mock.calls.filter(([, options]) => options?.method === "POST"),
  ).toHaveLength(1);
  expect(send).toHaveBeenCalledTimes(1);
});

it("refreshes a deleted model and keeps the draft for an explicit new selection", async () => {
  const send = vi.fn(async () => problem(409, "model_unavailable"));
  let reads = 0;
  fetchChat({
    readHistory: () =>
      reads === 1 ? history([], model.id) : history([], null),
    readModels: () => Response.json(page(++reads === 1 ? [model] : [another])),
    send,
  });
  const view = await readyChat();
  enter(view, "Keep this", model.id);
  await submit(view);
  view.render();
  await settle();
  const tree = view.render();
  expect(reads).toBe(2);
  expect(renderToStaticMarkup(tree)).toContain("Choose an available model");
  expect(control(tree, "select").value).toBe("");
  expect(control(tree, "textarea").value).toBe("Keep this");
  expect(control(tree, "button", "Send").disabled).toBe(true);
  expect(send).toHaveBeenCalledTimes(1);
});

it("shows a committed reply even when its model was deleted during the send", async () => {
  const assistant = { ...message("2", "Saved reply", model), modelId: null };
  const send = vi.fn(async () =>
    Response.json({
      conversation: conversation(null),
      userMessage: message("1", "Hello"),
      assistantMessage: assistant,
      chargedBotties: 5,
      bottiesBalance: 145,
    }),
  );
  fetchChat({ readModels: () => Response.json(page([model, another])), send });
  const view = await readyChat();
  enter(view, "Hello", model.id);
  await submit(view);
  const tree = view.render();
  const markup = renderToStaticMarkup(tree);
  expect(markup).toContain("Saved reply");
  expect(markup).toContain("<strong>local:one</strong>");
  expect(markup).not.toContain(`value="${model.id}"`);
  expect(markup).toContain(`value="${another.id}"`);
  expect(control(tree, "select").value).toBe("");
});

it("fetches another CSRF token on the next explicit submission", async () => {
  const send = vi.fn<(options?: RequestInit) => Promise<Response>>(async () =>
    problem(403, "csrf_failed"),
  );
  fetchChat({ send });
  const view = await readyChat();
  enter(view, "Keep this", model.id);
  await submit(view);
  view.render();
  await settle();
  expect(renderToStaticMarkup(view.render())).toContain(
    "security token expired",
  );
  expect(send).toHaveBeenCalledTimes(1);
  await submit(view);
  expect(send.mock.calls.map(([options]) => options?.headers)).toEqual([
    { "Content-Type": "application/json", "X-CSRF-TOKEN": "csrf-1" },
    { "Content-Type": "application/json", "X-CSRF-TOKEN": "csrf-2" },
  ]);
});

it("explains an empty selector and allows a failed read to be retried", async () => {
  let reads = 0;
  fetchChat({
    readModels: () =>
      ++reads === 1 ? problem(500, "internal_error") : Response.json(page([])),
  });
  const view = await readyChat();
  expect(renderToStaticMarkup(view.render())).toContain(
    "Could not load the chat",
  );
  control(view.render(), "button", "Try again").onClick!();
  view.render();
  await settle();
  expect(renderToStaticMarkup(view.render())).toContain(
    "No models are available",
  );
  expect(control(view.render(), "button", "Send").disabled).toBe(true);
});

it("shows an unavailable bot when access is withdrawn", async () => {
  fetchChat({ readHistory: () => problem(404, "bot_not_found") });
  const view = await readyChat();
  expect(renderToStaticMarkup(view.render())).toContain(
    "This bot is unavailable.",
  );
  expect(elements(view.render()).some(({ type }) => type === "form")).toBe(
    false,
  );
});
