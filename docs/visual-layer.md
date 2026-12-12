# Visual layer and the System Model canvas

*Status: design draft for an Issue run. Its deciding sentences become Decision entities in the same pull request, and get trace markers then.*

## Intent

The team will work inside a khora. Seeing the graph is how it will understand it, above all the system model: the [[Waypoint v1.0.0]] kinds (Goal, User Need, Feature, Component, Check, Risk), kept twice as an intended model the team owns and an observed model agents derive from `src/`.

The first deliverable is a workable canvas of that model: every waypoint visible as a card that shows its kind, its relationships drawn as labelled edges, and each note editable from the canvas. Changes are made in the notes. The canvas makes them reachable.

## Goals

- Bring Unity's visual layer into khora: `[Presentation]` in the types, the khora plugin's canvas extension, components, and the newer layout engine with snapshots.
- A `dashboards/System Model.canvas` where each waypoint is a native file card, dressed with its kind's badge and colour, editable in place.
- Relationship edges between waypoint cards, labelled with the relationship key (`motivates`, `supported_by`, `contains`, `implemented_by`, `decomposes_into`, `validates`, `threatens`).

## Non-goals

- Gaps between the intended and the observed model. The data supports it; the canvas does not show it yet.
- Tours on the canvas (picking a tour, showing its stops and bridges).
- Writing changes back from the canvas into the notes. Kept in mind: an agent could later turn new cards and edges into entities through the CLI.
- Unity's venture-specific types and components (Belief, Concept, Task, Organization and the cards built on them).

## Anti-goals

- A canvas that only looks right: if a note cannot be opened and edited from its card, it fails.
- Layout written by hand by an agent. Positions come from the engine.
- Visual rules read by data operations. `[Presentation]` is ignored by validation, queries and sync.

## Constraints

- Vault I/O through the Obsidian CLI; types changed through `create … overwrite`, then validated.
- Adding `[Presentation]` to `BaseEntity v1.0.0` and to the waypoint kinds is an ontology change. Agreed in the brainstorming session of 07.12.2026.
- `.obsidian/` and `dashboards/views/` changes need an owner's review (CODEOWNERS).
- The plugin's `main.js` is a compiled bundle without source. The only difference between Unity's bundle and khora's is an 18-line hook in `onload` that loads `canvas.js`.
- The engine must keep khora's portability: `khora_common` for the CLI, temp folder and vault name, no hard-coded `Unity`, lowercase `blob/` and `dashboards/`.

## Approaches

| | Approach | Trade-off |
|---|---|---|
| A | Unity's custom HTML cards (`{"entity": …}` cards rendered by components) | Best looking; a card is a picture, editing needs the note opened beside it |
| B | Native Obsidian file cards, no plugin work | Edit in place; raw properties show and kind is only a colour |
| **C (chosen)** | Native file cards, dressed by the ported plugin | Edit in place, kind badge and colour from `[Presentation]`; needs the plugin port |

C was picked because it is the only one where the canvas is both readable and the place to edit, and its decoration code is the same code the rest of the Unity port brings.

## Design

### 1. Plugin

- Add Unity's `canvas.js` and `styles.css` to `.obsidian/plugins/khora/`. Change: `ENTITY_ROOT = "blob/"`, `COMPONENTS = "dashboards/components"`, remove the Unity-only `Truffle Brain` origin check.
- Patch `main.js` with Unity's loader hook (load `canvas.js` in `onload`, write `canvas-error.log` on failure).
- The queue root in `canvas.js` must match `khora-tmp`, including `KHORA_OBSIDIAN_TMP` and Linux headless.

### 2. Engine

- Port Unity's additions into khora's `khora-canvas.py`: `{"entity": …}` cards, `entity-hub`, `graph` (Kamada-Kawai), group roles and edge kinds in the `<canvas>.khora.json` sidecar, `snapshot`, `presentation`.
- Route all CLI and queue calls through `khora_common`. Keep khora's existing tests passing; add tests for the new layout code that runs without Obsidian.
- New: a `system-model` command that builds the layout from the graph without agent judgement. It reads every particular waypoint, places one file card per waypoint, and draws one labelled edge per relationship between two placed waypoints.

### 3. Presentation in the types

- `BaseEntity v1.0.0` gets Unity's base `[Presentation]`.
- `Waypoint v1.0.0` gets the shared look: file-card treatment, properties hidden, `expose = ["properties__model", "properties__status"]`, deprecated dimmed.
- Each kind sets its badge (icon and label) and colour, following the Cognitive Tours app: Feature green, Component purple, Check pink, Goal and User Need warm, Risk red.
- Decision and Question get badges too, since tours and the model point at them.

### 4. The canvas

- `dashboards/System Model.canvas`, with a Spec card owned by the team.
- First layout: columns by kind, left to right: Goals, User Needs, Features, Components, with Checks and Risks in a column after Features. Edges cross columns; for this canvas the "no long edges" rule of `Render Canvas` does not hold.
- If columns read badly, switch to the `graph` layout (free placement) and compare by snapshot.
- Re-render after adding or removing waypoints: `bash .claude/scripts/khora-canvas system-model`. Edits to an existing waypoint show at once.

### 5. Other components

Port the generic components and those whose types exist in khora: `entity`, `type`, `group-count`, `group-reservoir`, `loop`, `loop-structure`, `decision`, `conversation`, `letter`. Adapt paths and property names to khora's types. Leave the rest in Unity.

### 6. Process and docs

- `Render Canvas v1.0.0` is updated: `[Presentation]`, components, snapshots, and the edge rule's exception for model canvases.
- Kit decision 15 is updated from the new Decisions.
- Agents look at every canvas they render (`khora-canvas snapshot`) before handing it over.

## Left to the builder

- Exact CSS for badges, hidden properties and dimming.
- Column widths, card heights, spacing.
- How the `system-model` command orders cards inside a column (suggested: by relationship order, so edges cross less).
