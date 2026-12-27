/**
 * The "new version, reload" bar. The build writes version.json next to the page; the page polls it
 * and shows the bar when a newer build has gone live.
 */
export interface UpdateCheckOptions {
  buildId: string;
  url: string;
  onNewVersion: (version: string) => void;
  fetchImpl?: typeof fetch;
  everyMs?: number;
}

export async function checkOnce(o: UpdateCheckOptions): Promise<boolean> {
  try {
    const res = await (o.fetchImpl ?? fetch)(`${o.url}?t=${Date.now()}`, { cache: "no-store" });
    if (!res.ok) return false;
    const body = (await res.json()) as { version?: unknown };
    if (typeof body.version === "string" && body.version !== o.buildId) {
      o.onNewVersion(body.version);
      return true;
    }
  } catch {
    // Offline or a deploy in progress: try again later.
  }
  return false;
}

export function watchForUpdates(o: UpdateCheckOptions): () => void {
  let done = false;
  const tick = async () => {
    if (!done && (await checkOnce(o))) done = true;
  };
  const timer = setInterval(tick, o.everyMs ?? 5 * 60_000);
  const onVisible = () => {
    if (document.visibilityState === "visible") void tick();
  };
  document.addEventListener("visibilitychange", onVisible);
  void tick();
  return () => {
    clearInterval(timer);
    document.removeEventListener("visibilitychange", onVisible);
  };
}
