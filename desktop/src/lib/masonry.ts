/** カードの横と縦の間 */
const GAP = 4;
const ROW = 10;
const LEAST_WIDTH = 196;

/** 高さの違うカードを、そのとき一番短い列へ順に置く */
export function stack(heights: number[], columns: number): { places: { column: number; top: number }[]; end: number } {
  const ends = Array<number>(columns).fill(0);
  const places = heights.map((height) => {
    const column = ends.indexOf(Math.min(...ends));
    const top = ends[column]!;
    ends[column] = top + height + ROW;
    return { column, top };
  });
  return { places, end: Math.max(...ends) };
}

/** 中のカードを段違いに並べ、大きさや枚数が変わるたびに並べ直す */
export function masonry(grid: HTMLElement): () => void {
  const cards = () => [...grid.children] as HTMLElement[];

  function arrange() {
    const { paddingLeft, paddingRight, paddingTop } = getComputedStyle(grid);
    const [left, top] = [parseFloat(paddingLeft), parseFloat(paddingTop)];
    const room = grid.clientWidth - left - parseFloat(paddingRight);
    const columns = Math.max(2, Math.floor((room + GAP) / (LEAST_WIDTH + GAP)));
    const width = (room - GAP * (columns - 1)) / columns;
    const all = cards();
    for (const card of all) card.style.width = `${width}px`;
    const { places, end } = stack(all.map((card) => card.offsetHeight), columns);
    all.forEach((card, i) => {
      const place = places[i]!;
      card.style.left = `${left + place.column * (width + GAP)}px`;
      card.style.top = `${top + place.top}px`;
    });
    grid.style.setProperty("--end", `${top + end}px`);
  }

  const sizes = new ResizeObserver(arrange);
  const contents = new MutationObserver((changes) => {
    for (const node of changes.flatMap((change) => [...change.removedNodes])) {
      if (node instanceof HTMLElement && !node.isConnected) sizes.unobserve(node);
    }
    watch();
  });
  function watch() {
    for (const card of cards()) sizes.observe(card);
    arrange();
  }
  sizes.observe(grid);
  contents.observe(grid, { childList: true });
  watch();

  return () => {
    sizes.disconnect();
    contents.disconnect();
    for (const card of cards()) card.style.width = card.style.left = card.style.top = "";
  };
}
