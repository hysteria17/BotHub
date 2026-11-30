import { isValidElement, type ReactElement, type ReactNode } from "react";
import { afterEach, expect, it, vi } from "vitest";
import { ModelForm } from "./ModelForm";
import { ModelsTab } from "./ModelsTab";
import type { SavedModel } from "./modelApi";

type Effect = () => void | (() => void);
type Slot = {
  value?: unknown;
  dependencies?: readonly unknown[];
  cleanup?: void | (() => void);
};

const hooks = vi.hoisted(() => ({
  active: undefined as HookRender | undefined,
}));

// Drive component handlers without a browser or a DOM dependency.
class HookRender {
  private slots: Slot[] = [];
  private effects: (() => void)[] = [];
  private index = 0;

  constructor(private readonly component: () => ReactNode) {}

  render() {
    this.index = 0;
    hooks.active = this;
    let tree: ReactNode;
    try {
      tree = this.component();
    } finally {
      hooks.active = undefined;
    }
    for (const effect of this.effects.splice(0)) {
      effect();
    }
    return tree;
  }

  slot(initial?: () => unknown) {
    const index = this.index++;
    return (this.slots[index] ??= { value: initial?.() });
  }

  memo(slot: Slot, dependencies: readonly unknown[]) {
    if (
      dependencies.every((value, index) =>
        Object.is(value, slot.dependencies?.[index]),
      ) &&
      slot.dependencies?.length === dependencies.length
    ) {
      return false;
    }
    slot.dependencies = dependencies;
    return true;
  }

  effect(effect: Effect, dependencies: readonly unknown[]) {
    const slot = this.slot();
    if (this.memo(slot, dependencies)) {
      this.effects.push(() => {
        slot.cleanup?.();
        slot.cleanup = effect();
      });
    }
  }
}

vi.mock("react", async (original) => ({
  ...(await original<typeof import("react")>()),
  useState: (initial: unknown) => {
    const slot = hooks.active!.slot(() =>
      typeof initial === "function" ? initial() : initial,
    );
    return [
      slot.value,
      (next: unknown) => {
        slot.value = typeof next === "function" ? next(slot.value) : next;
      },
    ];
  },
  useRef: (initial: unknown) =>
    hooks.active!.slot(() => ({ current: initial })).value,
  useEffect: (effect: Effect, deps: readonly unknown[]) =>
    hooks.active!.effect(effect, deps),
  useCallback: (callback: unknown, deps: readonly unknown[]) => {
    const active = hooks.active!;
    const slot = active.slot();
    if (active.memo(slot, deps)) {
      slot.value = callback;
    }
    return slot.value;
  },
}));

type ElementProps = {
  children?: ReactNode | ((attributes: { id: string }) => ReactNode);
  disabled?: boolean;
  label?: string;
  role?: string;
  onClick?: () => void;
  onChange?: (event: { target: { value: string } }) => void;
  onSubmit?: (event: { preventDefault: () => void }) => void;
  type?: string;
  value?: string;
};

function elements(node: ReactNode): ReactElement<ElementProps>[] {
  if (Array.isArray(node)) {
    return node.flatMap(elements);
  }
  if (!isValidElement<ElementProps>(node)) {
    return [];
  }
  const children = node.props.children;
  return [node, ...(typeof children === "function" ? [] : elements(children))];
}

function button(tree: ReactNode, text: string) {
  const match = elements(tree).find(
    ({ type, props }) => type === "button" && props.children === text,
  );
  expect(match, text).toBeDefined();
  return match!.props;
}

function field(tree: ReactNode, label: string) {
  const match = elements(tree).find(({ props }) => props.label === label);
  expect(match, label).toBeDefined();
  const render = match!.props.children as (attributes: {
    id: string;
  }) => ReactElement<ElementProps>;
  return render({ id: "field" }).props;
}

function text(tree: ReactNode) {
  return elements(tree).flatMap(({ props }) =>
    typeof props.children === "string" ? [props.children] : [],
  );
}

function submit(tree: ReactNode) {
  elements(tree).find(({ type }) => type === "form")!.props.onSubmit!({
    preventDefault() {},
  });
}

function settle() {
  return new Promise<void>((resolve) => setTimeout(resolve, 0));
}

const model: SavedModel = {
  id: "9007199254740994",
  name: "sample-model",
  apiBaseUrl: "http://127.0.0.1:11434/v1",
  requestCostBotties: 2,
  providerName: "Sample provider",
  description: "Sample description",
  hasApiToken: true,
};

afterEach(() => vi.unstubAllGlobals());

it("paginates, loads saved details, and requires confirmation before deleting and refreshing", async () => {
  const lastModel = { ...model, id: "2", name: "last model" };
  const firstPage = { items: [model], page: 0, pageSize: 25, hasNext: true };
  const lastPage = {
    items: [lastModel],
    page: 1,
    pageSize: 25,
    hasNext: false,
  };
  const fetchMock = vi
    .fn()
    .mockResolvedValueOnce(Response.json(firstPage))
    .mockResolvedValueOnce(Response.json(lastPage))
    .mockResolvedValueOnce(Response.json(lastModel))
    .mockResolvedValueOnce(Response.json({ token: "csrf" }))
    .mockResolvedValueOnce(new Response(null, { status: 204 }))
    .mockResolvedValueOnce(Response.json({ ...lastPage, items: [] }))
    .mockResolvedValueOnce(Response.json({ ...firstPage, hasNext: false }));
  vi.stubGlobal("fetch", fetchMock);
  const props = { onDenied: vi.fn(), onSessionEnded: vi.fn() };
  const view = new HookRender(() => ModelsTab(props));

  expect(text(view.render())).toContain("Loading models…");
  await settle();
  expect(button(view.render(), "Previous").disabled).toBe(true);
  button(view.render(), "Next").onClick!();
  view.render();
  await settle();
  expect(button(view.render(), "Next").disabled).toBe(true);

  button(view.render(), lastModel.name).onClick!();
  expect(text(view.render())).toContain("Loading model…");
  await settle();
  expect(text(view.render())).toContain("Stored");
  button(view.render(), "Delete model").onClick!();
  expect(text(view.render())).toContain(
    "Permanently delete this saved model configuration?",
  );
  button(view.render(), "Cancel").onClick!();
  expect(fetchMock).toHaveBeenCalledTimes(3);

  button(view.render(), "Delete model").onClick!();
  const confirm = button(view.render(), "Permanently delete").onClick!;
  confirm();
  confirm();
  await settle();
  expect(text(view.render())).toContain("Model deleted.");
  await settle();
  expect(button(view.render(), model.name)).toBeDefined();
  expect(button(view.render(), "Previous").disabled).toBe(true);
  expect(fetchMock.mock.calls.map(([url]) => url)).toEqual([
    "/api/v1/models?page=0",
    "/api/v1/models?page=1",
    "/api/v1/models/2",
    "/api/v1/auth/csrf-token",
    "/api/v1/models/2",
    "/api/v1/models?page=1",
    "/api/v1/models?page=0",
  ]);
  expect(fetchMock.mock.calls[4][1]).toMatchObject({
    method: "DELETE",
    headers: { "X-CSRF-TOKEN": "csrf" },
  });
});

it.each([
  [401, "authentication_required", "onSessionEnded"],
  [403, "access_denied", "onDenied"],
] as const)(
  "reuses protected-page behavior when access changes (%s)",
  async (status, code, callback) => {
    vi.stubGlobal(
      "fetch",
      vi.fn().mockResolvedValue(Response.json({ code }, { status })),
    );
    const props = { onDenied: vi.fn(), onSessionEnded: vi.fn() };
    const view = new HookRender(() => ModelsTab(props));
    view.render();
    await settle();
    expect(props[callback]).toHaveBeenCalledOnce();
  },
);

it("tests only explicit credentials, clears stale feedback, and blocks competing submissions", async () => {
  const fetchMock = vi
    .fn()
    .mockResolvedValueOnce(Response.json({ token: "csrf" }));
  let finish: (response: Response) => void = () => {};
  fetchMock.mockReturnValueOnce(
    new Promise<Response>((resolve) => {
      finish = resolve;
    }),
  );
  vi.stubGlobal("fetch", fetchMock);
  const props = {
    model,
    onSaved: vi.fn(),
    onCancel: vi.fn(),
    onAccessError: vi.fn(),
    onUnavailable: vi.fn(),
  };
  const view = new HookRender(() => ModelForm(props));
  const initial = view.render();
  expect(button(initial, "Test connection").disabled).toBe(true);
  const tokenSelect = elements(initial).find(({ type }) => type === "select")!;
  tokenSelect.props.onChange!({ target: { value: "replace" } });
  expect(field(view.render(), "API token").type).toBe("password");
  expect(field(view.render(), "API token").value).toBe("");
  field(view.render(), "API token").onChange!({
    target: { value: "synthetic-replacement" },
  });

  const current = view.render();
  const test = button(current, "Test connection").onClick!;
  test();
  test();
  submit(current);
  await settle();
  expect(fetchMock).toHaveBeenCalledTimes(2);
  expect(fetchMock.mock.calls[1][1]).toMatchObject({
    body: JSON.stringify({
      apiBaseUrl: model.apiBaseUrl,
      name: model.name,
      apiToken: "synthetic-replacement",
    }),
  });
  expect(button(view.render(), "Testing…").disabled).toBe(true);
  finish(Response.json({ connected: true }));
  await settle();
  expect(text(view.render())).toContain("Connection successful.");
  field(view.render(), "Request cost (Botties)").onChange!({
    target: { value: "3" },
  });
  expect(text(view.render())).toContain("Connection successful.");
  field(view.render(), "Model identifier").onChange!({
    target: { value: "changed tag" },
  });
  expect(text(view.render())).not.toContain("Connection successful.");
});

it("preserves pending input on a CSRF error and only retries on submission with a fresh token", async () => {
  const fetchMock = vi
    .fn()
    .mockResolvedValueOnce(Response.json({ token: "old" }))
    .mockResolvedValueOnce(
      Response.json({ code: "csrf_failed" }, { status: 403 }),
    )
    .mockResolvedValueOnce(Response.json({ token: "fresh" }))
    .mockResolvedValueOnce(Response.json({ ...model, name: "new tag" }));
  vi.stubGlobal("fetch", fetchMock);
  const props = {
    model,
    onSaved: vi.fn(),
    onCancel: vi.fn(),
    onAccessError: vi.fn(),
    onUnavailable: vi.fn(),
  };
  const view = new HookRender(() => ModelForm(props));
  field(view.render(), "Model identifier").onChange!({
    target: { value: "new tag" },
  });
  submit(view.render());
  await settle();
  expect(text(view.render())).toContain(
    "The security token expired. Try again.",
  );
  expect(field(view.render(), "Model identifier").value).toBe("new tag");
  expect(fetchMock).toHaveBeenCalledTimes(2);
  submit(view.render());
  await settle();
  expect(props.onSaved).toHaveBeenCalledWith({ ...model, name: "new tag" });
  expect(fetchMock.mock.calls[3][1]).toMatchObject({
    method: "PATCH",
    headers: { "X-CSRF-TOKEN": "fresh" },
    body: '{"name":"new tag"}',
  });
});

it("reports a model that disappears between listing and opening", async () => {
  const emptyPage = { items: [], page: 0, pageSize: 25, hasNext: false };
  const fetchMock = vi
    .fn()
    .mockResolvedValueOnce(Response.json({ ...emptyPage, items: [model] }))
    .mockResolvedValueOnce(
      Response.json({ code: "model_not_found" }, { status: 404 }),
    )
    .mockResolvedValueOnce(Response.json(emptyPage));
  vi.stubGlobal("fetch", fetchMock);
  const props = { onDenied: vi.fn(), onSessionEnded: vi.fn() };
  const view = new HookRender(() => ModelsTab(props));
  view.render();
  await settle();
  button(view.render(), model.name).onClick!();
  view.render();
  await settle();
  const unavailable = view.render();
  expect(text(unavailable)).toContain("This model is unavailable.");
  button(unavailable, "Back to models").onClick!();
  await settle();
  expect(text(view.render())).toContain("No models on this page.");
});

it("displays a provider timeout and a duplicate name without discarding the form", async () => {
  const timeout = "The model provider did not reply within 60 seconds.";
  const conflict = "A model with this identifier already exists.";
  const fetchMock = vi
    .fn()
    .mockResolvedValueOnce(Response.json({ token: "test" }))
    .mockResolvedValueOnce(
      Response.json(
        { code: "model_provider_timeout", detail: timeout },
        { status: 504 },
      ),
    )
    .mockResolvedValueOnce(Response.json({ token: "create" }))
    .mockResolvedValueOnce(
      Response.json(
        { code: "model_name_already_exists", detail: conflict },
        { status: 409 },
      ),
    );
  vi.stubGlobal("fetch", fetchMock);
  const props = {
    onSaved: vi.fn(),
    onCancel: vi.fn(),
    onAccessError: vi.fn(),
    onUnavailable: vi.fn(),
  };
  const view = new HookRender(() => ModelForm(props));
  field(view.render(), "API base URL").onChange!({
    target: { value: model.apiBaseUrl },
  });
  field(view.render(), "Model identifier").onChange!({
    target: { value: model.name },
  });
  button(view.render(), "Test connection").onClick!();
  await settle();
  expect(text(view.render())).toContain(timeout);
  submit(view.render());
  await settle();
  expect(text(view.render())).toContain(conflict);
  expect(field(view.render(), "Model identifier").value).toBe(model.name);
  expect(props.onSaved).not.toHaveBeenCalled();
  expect(fetchMock.mock.calls[3][1]).toMatchObject({
    method: "POST",
    headers: { "Content-Type": "application/json", "X-CSRF-TOKEN": "create" },
    body: JSON.stringify({
      apiBaseUrl: model.apiBaseUrl,
      name: model.name,
      requestCostBotties: 0,
      apiToken: "",
    }),
  });
});
