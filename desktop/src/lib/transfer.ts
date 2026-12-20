// ブラウザなど、アプリの外からドラッグされたり貼り付けられたりしたURL

/** アプリの外から、URLかもしれないものがドラッグされているか。落とすまで中身は見えない */
export const mayHaveUrls = (data: DataTransfer | null) =>
  data !== null && !data.types.includes("text/x-shiori") && ["text/uri-list", "text/plain"].some((t) => data.types.includes(t));

export function urlsIn(data: DataTransfer | null): string[] {
  const lines = (type: string) => (data?.getData(type) ?? "").split(/\r?\n/).map((line) => line.trim());
  const isUrl = (line: string) => /^https?:\/\/\S+$/i.test(line);
  const listed = lines("text/uri-list").filter(isUrl);
  return [...new Set(listed.length > 0 ? listed : lines("text/plain").filter(isUrl))];
}
