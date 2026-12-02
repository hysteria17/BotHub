import { Children, isValidElement, type ReactNode } from "react";
import { renderToStaticMarkup } from "react-dom/server";
import { afterEach, expect, it, vi } from "vitest";
import { HookRender } from "../test/HookRender";
import { BotCatalog } from "../catalog/BotCatalog";
import { BotDetail } from "../catalog/BotDetail";
import { App } from "./App";
import { AppHeader } from "./AppHeader";

const me = "/api/v1/users/me";
const csrf = "/api/v1/auth/csrf-token";
const logout = "/api/v1/auth/logout";
const account = {
  id: "42",
  username: "Example account",
  bottiesBalance: 150,
  isAdmin: false,
};

function directChildProps<P>(
  tree: ReactNode,
  component: (props: P) => ReactNode,
) {
  if (isValidElement<{ children?: ReactNode }>(tree)) {
    for (const child of Children.toArray(tree.props.children)) {
      if (isValidElement<P>(child) && child.type === component) {
        return child.props;
      }
    }
  }
  throw new Error("Expected an application child component");
}

function view(pathname: string, search = "") {
  const app = new HookRender(() => App({ pathname, search }));
  const header = new HookRender(() =>
    AppHeader(directChildProps(app.render(), AppHeader)),
  );
  return { app, header };
}

function control(tree: ReactNode, label: string): (() => void) | undefined {
  if (isValidElement<{ children?: ReactNode; onClick?: () => void }>(tree)) {
    if (tree.type === "button" && tree.props.children === label) {
      return tree.props.onClick;
    }
    for (const child of Children.toArray(tree.props.children)) {
      const click = control(child, label);
      if (click) return click;
    }
  }
}

function installFetch(...responses: (Response | Promise<Response>)[]) {
  const fetchMock = vi.fn<typeof fetch>();
  for (const response of responses) {
    fetchMock.mockImplementationOnce(async () => response);
  }
  vi.stubGlobal("fetch", fetchMock);
  return fetchMock;
}

function installWindow() {
  const navigation = Object.assign(new EventTarget(), {
    location: { replace: vi.fn(), search: "" },
  });
  vi.stubGlobal("window", navigation);
  return navigation.location.replace;
}

function settle() {
  return new Promise<void>((resolve) => setTimeout(resolve, 0));
}

afterEach(() => vi.unstubAllGlobals());

it.each([
  { role: "anonymous", status: 401, isAdmin: false, paths: ["/sign-in"] },
  {
    role: "regular account",
    status: 200,
    isAdmin: false,
    paths: ["/account", "/bots"],
  },
  {
    role: "administrator",
    status: 200,
    isAdmin: true,
    paths: ["/account", "/bots", "/admin"],
  },
])(
  "renders the exact header actions for $role",
  async ({ status, isAdmin, paths }) => {
    const fetchMock = installFetch(
      Response.json({ ...account, isAdmin }, { status }),
    );
    const { header } = view("/");
    const loading = renderToStaticMarkup(header.render());
    expect(loading).toContain('href="/" aria-label="BotHub home"');
    expect(loading).not.toContain('aria-label="Account"');
    await settle();

    const tree = header.render();
    const markup = renderToStaticMarkup(tree);
    expect(
      [...markup.matchAll(/href="([^"]+)"/g)].map((match) => match[1]),
    ).toEqual(["/", ...paths]);
    expect(markup.includes('href="/bots">My Bots</a>')).toBe(status === 200);
    expect(Boolean(control(tree, "Sign out"))).toBe(status === 200);
    expect(fetchMock.mock.calls.map(([url]) => url)).toEqual([me]);
  },
);

it("restores the administrator on administration, home, and back to administration", async () => {
  const replace = installWindow();
  const fetchMock = installFetch(
    ...Array.from({ length: 3 }, () =>
      Response.json({ ...account, isAdmin: true }),
    ),
  );
  for (const pathname of ["/admin", "/", "/admin"]) {
    const { header } = view(pathname);
    header.render();
    await settle();
    const markup = renderToStaticMarkup(header.render());
    expect(markup).toContain('href="/" aria-label="BotHub home"');
    expect(markup).toContain('href="/admin"');
    expect(markup).not.toContain('href="/sign-in"');
  }
  expect(replace).not.toHaveBeenCalled();
  expect(fetchMock.mock.calls.map(([url]) => url)).toEqual([me, me, me]);
});

it.each([false, true])(
  "signs out from the catalog with isAdmin=%s",
  async (isAdmin) => {
    const replace = installWindow();
    const fetchMock = installFetch(
      Response.json({ ...account, isAdmin }),
      Response.json({ token: "session-token" }),
      new Response(null, { status: 204 }),
      new Response(null, { status: 401 }),
    );
    const { header } = view("/");
    header.render();
    await settle();

    const signOut = control(header.render(), "Sign out");
    expect(signOut).toBeDefined();
    signOut?.();
    signOut?.();
    await settle();

    expect(fetchMock.mock.calls.map(([url]) => url)).toEqual([
      me,
      csrf,
      logout,
    ]);
    expect(fetchMock).toHaveBeenLastCalledWith(logout, {
      credentials: "same-origin",
      method: "POST",
      headers: { "X-CSRF-TOKEN": "session-token" },
    });
    expect(replace).toHaveBeenCalledExactlyOnceWith("/sign-in");
    expect(renderToStaticMarkup(header.render())).toContain('href="/sign-in"');

    const home = view("/");
    home.header.render();
    await settle();
    expect(renderToStaticMarkup(home.header.render())).toContain(
      'href="/sign-in"',
    );
    expect(control(home.header.render(), "Sign out")).toBeUndefined();
  },
);

it("offers a sign-out retry and treats an already ended session as signed out", async () => {
  const replace = installWindow();
  installFetch(
    Response.json(account),
    Response.json({ token: "session-token" }),
    new Response(null, { status: 500 }),
    Response.json({ token: "new-token" }),
    new Response(null, { status: 401 }),
  );
  const { header } = view("/");
  header.render();
  await settle();
  control(header.render(), "Sign out")!();
  await settle();
  expect(renderToStaticMarkup(header.render())).toContain(
    "Could not sign out. Try again.",
  );
  expect(replace).not.toHaveBeenCalled();

  control(header.render(), "Sign out")!();
  await settle();
  expect(replace).toHaveBeenCalledExactlyOnceWith("/sign-in");
});

it.each([
  {
    pathname: "/",
    endpoint: "/api/v1/catalog/bots?q=study&page=2",
    status: 401,
  },
  {
    pathname: "/catalog/bots/42",
    endpoint: "/api/v1/catalog/bots/42",
    status: 403,
  },
  {
    pathname: "/catalog/bots/42",
    endpoint: "/api/v1/catalog/bots/42",
    status: 500,
  },
])(
  "loads $pathname while the session check is pending and stays public after $status",
  async ({ pathname, endpoint, status }) => {
    const replace = installWindow();
    let finishSession!: (response: Response) => void;
    const pending = new Promise<Response>((resolve) => {
      finishSession = resolve;
    });
    const bot = {
      id: "42",
      name: "Study Bot",
      author: "Author",
      description: "Public",
    };
    const fetchMock = installFetch(
      pending,
      pathname === "/"
        ? Response.json({
            items: [bot],
            page: 2,
            hasNext: false,
            pageSize: 25,
            q: "study",
          })
        : Response.json(bot),
      Response.json(account),
    );
    const { app, header } = view(pathname, "?q=study&page=2");
    const page = new HookRender(() => {
      const tree = app.render();
      return pathname === "/"
        ? BotCatalog(directChildProps(tree, BotCatalog))
        : BotDetail(directChildProps(tree, BotDetail));
    });
    page.render();
    expect(fetchMock.mock.calls.map(([url]) => url)).toEqual([me, endpoint]);
    await settle();
    if (pathname === "/") {
      expect(control(page.render(), "Previous")).toBeDefined();
    } else {
      expect(renderToStaticMarkup(page.render())).toContain("Study Bot");
    }
    finishSession(new Response(null, { status }));
    await settle();
    expect(replace).not.toHaveBeenCalled();

    const tree = header.render();
    if (status === 500) {
      expect(renderToStaticMarkup(tree)).toContain(
        "Could not check your sign-in status.",
      );
      control(tree, "Try again")!();
      header.render();
      await settle();
      expect(renderToStaticMarkup(header.render())).toContain(
        'href="/account"',
      );
      expect(fetchMock.mock.calls.map(([url]) => url)).toEqual([
        me,
        endpoint,
        me,
      ]);
    }
  },
);
