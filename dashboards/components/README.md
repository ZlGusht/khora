# Components

HTML cards for the visual layer. A type's `[Presentation]` names its `component`; the khora plugin
(`.obsidian/plugins/khora/canvas.js`) renders it wherever a `khora` code block asks for it:

    ```khora
    card: Khora
    ```

or, for a component that is not about one entity:

    ```khora
    view: <component>
    input: {"key": "value"}
    ```

Each file is the body of an async function `(ctx, dv, h, input)` that returns an HTML string.

- `ctx.entity`, `ctx.info` ({file, fm, presentation, types, type}), `ctx.page` (Dataview page), `ctx.gist(n)`, `ctx.read()`
- `dv`: the Dataview API. `h`: visual primitives (link, chip, stat, stats, track, bar, spark, meta, title, near, date, esc, arr, name).
- Wrap detail in `h.near(...)`: it is hidden at mid zoom for types whose `zoom.mid = "title"`, and always when zoomed far out.
- `group-<role>.js` files summarise a canvas group on its label: `ctx.members` = resolved entities inside it.

Styles live in `.obsidian/plugins/khora/styles.css`, keyed on the ontology (data-khora-* attributes).
