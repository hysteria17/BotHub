import { chatPath } from "../chat/chatPaths";
import { detailPath, type CatalogBot } from "./catalogApi";
import { useCatalogRequest } from "./useCatalogRequest";

export function BotDetail({ botId }: { botId: string }) {
  const { result, retry } = useCatalogRequest<CatalogBot>(detailPath(botId));

  return (
    <section className="auth-panel catalog bot-detail">
      <a href="/">Back to catalog</a>
      {result.kind === "loading" && <p role="status">Loading bot…</p>}
      {result.kind === "unavailable" && <h2>This bot is unavailable.</h2>}
      {result.kind === "error" && (
        <div>
          <p role="alert">Could not load this bot.</p>
          <button type="button" onClick={retry}>
            Try again
          </button>
        </div>
      )}
      {result.kind === "loaded" && (
        <>
          <h2>{result.data.name}</h2>
          <p>By <span dangerouslySetInnerHTML={{ __html: result.data.author }} /></p>
          <p className="catalog-description">{result.data.description}</p>
          <a className="primary-link" href={chatPath(result.data.id)}>
            Start chat
          </a>
        </>
      )}
    </section>
  );
}
