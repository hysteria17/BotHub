import { request, withCsrf } from "../auth/authApi";
import { detailPath, type CatalogBot } from "../catalog/catalogApi";

interface Page<T> {
  items: T[];
  page: number;
  pageSize: number;
  hasNext: boolean;
}

export interface ChatModel {
  id: string;
  name: string;
  requestCostBotties: number;
}

interface Conversation {
  id: string;
  botId: string;
  modelId: string | null;
}

export interface ChatMessage {
  id: string;
  role: "user" | "assistant";
  content: string;
  modelId: string | null;
  modelName: string | null;
  createdAt: string;
}

interface History {
  conversation: Conversation | null;
  messages: Page<ChatMessage>;
}

interface SendResult {
  conversation: Conversation;
  userMessage: ChatMessage;
  assistantMessage: ChatMessage;
  chargedBotties: number;
  bottiesBalance: number;
}

export interface ChatData {
  bot: CatalogBot;
  models: ChatModel[];
  messages: ChatMessage[];
  modelId: string | null;
}

function currentPath(botId: string) {
  return `/bots/${encodeURIComponent(botId)}/conversations/current`;
}

async function loadModels(signal: AbortSignal) {
  const models: ChatModel[] = [];
  for (let page = 0; ; page++) {
    const result = await request<Page<ChatModel>>(`/chat-models?page=${page}`, {
      signal,
    });
    models.push(...result.items);
    if (!result.hasNext) return models;
  }
}

async function loadHistory(botId: string, signal: AbortSignal) {
  const messages: ChatMessage[] = [];
  for (let page = 0; ; page++) {
    const result = await request<History>(
      `${currentPath(botId)}?page=${page}`,
      {
        signal,
      },
    );
    messages.push(...result.messages.items);
    if (!result.messages.hasNext) {
      return { messages, modelId: result.conversation?.modelId ?? null };
    }
  }
}

export async function loadChat(botId: string, signal: AbortSignal) {
  const [bot, models, history] = await Promise.all([
    request<CatalogBot>(detailPath(botId), { signal }),
    loadModels(signal),
    loadHistory(botId, signal),
  ]);
  return { bot, models, ...history };
}

export async function sendChat(
  botId: string,
  content: string,
  modelId: string,
) {
  return request<SendResult>(
    `${currentPath(botId)}/messages`,
    await withCsrf({
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ content, modelId }),
    }),
  );
}
