const DRAFT_DATABASE = "gkd-rule-builder-feedback";
const DRAFT_STORE = "drafts";
const DRAFT_KEY = "latest";

export interface DraftStoreMessages {
  unavailable: string;
  quota: string;
  blocked: string;
  failed: string;
}

export function putFeedbackDraftRecord(
  value: unknown,
  messages: DraftStoreMessages,
): Promise<IDBValidKey> {
  return runDraftStore("readwrite", (store) => store.put(value, DRAFT_KEY), messages);
}

export function getFeedbackDraftRecord(
  messages: DraftStoreMessages,
): Promise<unknown> {
  return runDraftStore<unknown>("readonly", (store) => store.get(DRAFT_KEY), messages);
}

export function deleteFeedbackDraftRecord(
  messages: DraftStoreMessages,
): Promise<undefined> {
  return runDraftStore("readwrite", (store) => store.delete(DRAFT_KEY), messages);
}

async function runDraftStore<T>(
  mode: IDBTransactionMode,
  operation: (store: IDBObjectStore) => IDBRequest<T>,
  messages: DraftStoreMessages,
): Promise<T> {
  const database = await openDraftDatabase(messages);
  try {
    return await new Promise<T>((resolve, reject) => {
      let request: IDBRequest<T>;
      let transaction: IDBTransaction;
      try {
        transaction = database.transaction(DRAFT_STORE, mode);
        request = operation(transaction.objectStore(DRAFT_STORE));
      } catch (error) {
        reject(draftStorageError(messages, error));
        return;
      }

      let result: T;
      request.onsuccess = () => {
        result = request.result;
      };
      request.onerror = () => {
        reject(draftStorageError(messages, request.error ?? transaction.error));
      };
      transaction.oncomplete = () => resolve(result);
      transaction.onerror = () => {
        reject(draftStorageError(messages, transaction.error ?? request.error));
      };
      transaction.onabort = () => {
        reject(draftStorageError(messages, transaction.error ?? request.error));
      };
    });
  } finally {
    database.close();
  }
}

function openDraftDatabase(messages: DraftStoreMessages): Promise<IDBDatabase> {
  if (typeof indexedDB === "undefined") {
    return Promise.reject(new Error(messages.unavailable));
  }
  return new Promise((resolve, reject) => {
    const request = indexedDB.open(DRAFT_DATABASE, 1);
    request.onupgradeneeded = () => {
      const database = request.result;
      if (!database.objectStoreNames.contains(DRAFT_STORE)) {
        database.createObjectStore(DRAFT_STORE);
      }
    };
    request.onsuccess = () => resolve(request.result);
    request.onerror = () => reject(draftStorageError(messages, request.error));
    request.onblocked = () => reject(new Error(messages.blocked));
  });
}

function draftStorageError(messages: DraftStoreMessages, error: unknown): Error {
  const name =
    error && typeof error === "object"
      ? (error as { name?: unknown }).name
      : undefined;
  if (name === "QuotaExceededError") {
    return new Error(messages.quota);
  }
  if (name === "SecurityError" || name === "NotAllowedError") {
    return new Error(messages.blocked);
  }
  return new Error(messages.failed);
}
