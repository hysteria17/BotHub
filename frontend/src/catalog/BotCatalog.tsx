import workshopBot from "./assets/workshop-bot.png";
import { useEffect, useState } from "react";
import {
  catalogQuery,
  catalogSearch,
  detailPath,
  type CatalogPage,
  type CatalogQuery,
} from "./catalogApi";
import { useCatalogRequest } from "./useCatalogRequest";

function SearchForm({
  query,
  submit,
}: {
  query: string;
  submit: (query: string) => void;
}) {
  const [draft, setDraft] = useState(query);

  return (
    <form
      onSubmit={(event) => {
        event.preventDefault();
        setDraft(draft.trim());
        submit(draft.trim());
      }}
    >
      <label htmlFor="catalog-search">Search bots</label>
      <div className="catalog-actions">
        <input
          id="catalog-search"
          type="search"
          placeholder="Search by name or description"
          value={draft}
          onChange={(event) => setDraft(event.target.value)}
        />
        <button type="submit">Search</button>
        {(query || draft) && (
          <button
            type="button"
            onClick={() => {
              setDraft("");
              submit("");
            }}
          >
            Clear
          </button>
        )}
      </div>
    </form>
  );
}

export function BotCatalog({ search }: { search: string }) {
  const [query, setQuery] = useState(() => catalogQuery(search));
  const { result, retry } = useCatalogRequest<CatalogPage>(
    `/catalog/bots${catalogSearch(query)}`,
  );

  useEffect(() => {
    function restoreQuery() {
      setQuery(catalogQuery(window.location.search));
    }
    window.addEventListener("popstate", restoreQuery);
    return () => window.removeEventListener("popstate", restoreQuery);
  }, []);

  function navigate(next: CatalogQuery) {
    if (next.q === query.q && next.page === query.page) return;
    window.history.pushState(null, "", `/${catalogSearch(next)}`);
    setQuery(next);
  }

  return (
    <section className="auth-panel catalog catalog-home">
      <header className="catalog-hero">
        <div className="catalog-intro">
          <h2>Bot catalog</h2>
          <p>Explore published bots and choose one to start a conversation.</p>
        </div>
        <div className="catalog-art" aria-hidden="true">
          <img src={workshopBot} width="92" height="70" alt="" />
        </div>
      </header>
      <SearchForm
        key={query.q}
        query={query.q}
        submit={(q) =>
          navigate({ q, page: q && q === query.q ? query.page : 0 })
        }
      />
      {result.kind === "loading" && <p role="status">Loading bots…</p>}
      {(result.kind === "error" || result.kind === "unavailable") && (
        <div>
          <p role="alert">Could not load the bot catalog.</p>
          <button type="button" onClick={retry}>
            Try again
          </button>
        </div>
      )}
      {result.kind === "loaded" && (
        <>
          {result.data.items.length === 0 ? (
            <p className="catalog-empty" role="status">
              {result.data.page > 0
                ? "There are no bots on this page."
                : query.q
                  ? "No bots match your search."
                  : "No bots have been published yet."}
            </p>
          ) : (
            <ul className="catalog-cards">
              {result.data.items.map((bot) => (
                <li key={bot.id}>
                  <span className="bot-monogram" aria-hidden="true">
                    {Array.from(bot.name.trim())[0]}
                  </span>
                  <h3>
                    <a href={detailPath(bot.id)}>{bot.name}</a>
                  </h3>
                  <p>{bot.description}</p>
                </li>
              ))}
            </ul>
          )}
          <nav aria-label="Catalog pages" className="catalog-actions">
            <button
              type="button"
              disabled={result.data.page === 0}
              onClick={() => navigate({ ...query, page: result.data.page - 1 })}
            >
              Previous
            </button>
            <span>Page {result.data.page + 1}</span>
            <button
              type="button"
              disabled={!result.data.hasNext}
              onClick={() => navigate({ ...query, page: result.data.page + 1 })}
            >
              Next
            </button>
          </nav>
        </>
      )}
    </section>
  );
}
