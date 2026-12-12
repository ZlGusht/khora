/*
 * Khora canvas extension — the visual layer.
 *
 * Loaded by main.js (KhoraPlugin.onload) with: require(<plugin dir>/canvas.js).load(plugin)
 * Kept as a separate, readable source file because main.js is a compiled bundle without source.
 *
 * What it does
 *  1. Presentation: reads the `[Presentation]` section of every universal's TOML body and resolves it
 *     along the is_a chain (nearer wins; at equal depth the more specific type wins; `rules` accumulate,
 *     `place` and `zoom` merge per key). The data layer ([Metadata]) is never read or touched here.
 *  2. ```khora blocks: `card: <entity>` renders an entity through its type's component
 *     (dashboards/components/<component>.js); `view: <component>` + `input: {json}` renders any component.
 *     Works in notes and in canvas text cards. Re-renders when the vault's metadata changes.
 *  3. Canvas decoration: every card that shows an entity (file card, or text card holding a khora card block)
 *     gets data-khora-* attributes (type, chain, exposed properties, rule classes) so CSS can style by ontology.
 *     Groups get a member count and, when the canvas sidecar (<Canvas>.khora.json) gives them a role, a
 *     summary from dashboards/components/group-<role>.js on their label.
 *  4. Zoom levels: the canvas wrapper carries data-khora-zoom = far | mid | near and --khora-inv-scale,
 *     so CSS can hide detail and enlarge group labels when zoomed out.
 *  5. Queue command khora:presentation — writes the resolved presentation of every universal
 *     to <tmp>/khora/presentation/out/<id>.json (input: <tmp>/khora/presentation/in/<id>.json, any JSON).
 *
 * Canvas internals used (undocumented, stable since 1.1): view.canvas.nodes (Map), node.getData(),
 * node.nodeEl, node.labelEl, canvas.wrapperEl, canvas.scale / canvas.zoom.
 */
"use strict";
let obsidian; // handed in by main.js (this file cannot resolve the "obsidian" module itself)
const fs = require("fs");
const os = require("os");
const path = require("path");

const COMPONENTS = "dashboards/components";
const ENTITY_ROOT = "blob/";
const ZOOM_FAR = 0.34, ZOOM_MID = 0.65; // Obsidian unloads card contents below ~0.33

// ------------------------------------------------------------------ small utils
const arr = v => v == null ? [] : Array.isArray(v) ? v : [v];
const linkName = l => String(l || "").replace(/^\[\[|\]\]$/g, "").split("|")[0].trim();
const slug = s => String(s).replace(/ v\d+\.\d+\.\d+$/, "").toLowerCase().replace(/[^a-z0-9]+/g, "-").replace(/^-|-$/g, "");
const esc = s => String(s == null ? "" : s).replace(/[&<>"]/g, c => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;" }[c]));

// ------------------------------------------------------------------ TOML subset (only [Presentation*] sections)
// Scans the fenced ```toml body, tracking multi-line strings so headers inside Description are never matched,
// and parses only the Presentation tables: strings, numbers, booleans, arrays (multi-line), inline tables.
function extractToml(body) {
  const m = /```toml\s*\n([\s\S]*?)\n```/.exec(body || "");
  return m ? m[1] : "";
}
function presentationLines(toml) {
  const lines = toml.split("\n");
  const out = [];
  let inML = null, inPres = false;
  for (const line of lines) {
    if (inML) {
      if (line.includes(inML)) inML = null;
      if (inPres) out.push(line);
      continue;
    }
    const header = /^\s*\[([^\[\]]+)\]\s*(#.*)?$/.exec(line);
    if (header) { inPres = /^Presentation(\.|$)/.test(header[1].trim()); if (inPres) out.push(line); continue; }
    if (inPres) out.push(line);
    for (const q of ['"""', "'''"]) {
      const n = line.split(q).length - 1;
      if (n % 2 === 1) { inML = q; break; }
    }
  }
  return out.join("\n");
}
function parsePresentation(body) {
  const src = presentationLines(extractToml(body));
  if (!src.trim()) return null;
  let i = 0;
  const root = {};
  let table = root;
  const peek = () => src[i];
  const ws = (nl) => {
    for (;;) {
      const c = src[i];
      if (c === " " || c === "\t" || c === "\r" || (nl && c === "\n")) { i++; continue; }
      if (c === "#") { while (i < src.length && src[i] !== "\n") i++; continue; }
      break;
    }
  };
  const key = () => {
    ws(false);
    if (peek() === '"' || peek() === "'") return str();
    const s = i;
    while (i < src.length && /[A-Za-z0-9_\-.]/.test(src[i])) i++;
    return src.slice(s, i);
  };
  const str = () => {
    const q = src[i];
    if (src.startsWith(q.repeat(3), i)) {
      i += 3;
      const e = src.indexOf(q.repeat(3), i);
      const v = src.slice(i, e).replace(/^\n/, "");
      i = e + 3;
      return v;
    }
    i++;
    let v = "";
    while (i < src.length && src[i] !== q) {
      if (q === '"' && src[i] === "\\") { i++; v += ({ n: "\n", t: "\t" }[src[i]] ?? src[i]); i++; continue; }
      v += src[i++];
    }
    i++;
    return v;
  };
  const value = () => {
    ws(false);
    const c = peek();
    if (c === '"' || c === "'") return str();
    if (c === "[") {
      i++;
      const a = [];
      for (;;) {
        ws(true);
        if (peek() === "]") { i++; return a; }
        a.push(value());
        ws(true);
        if (peek() === ",") i++;
      }
    }
    if (c === "{") {
      i++;
      const o = {};
      for (;;) {
        ws(false);
        if (peek() === "}") { i++; return o; }
        const k = key();
        ws(false); i++; // '='
        setPath(o, k, value());
        ws(false);
        if (peek() === ",") i++;
      }
    }
    const s = i;
    while (i < src.length && !/[,\]\}\n#]/.test(src[i])) i++;
    const raw = src.slice(s, i).trim();
    if (raw === "true") return true;
    if (raw === "false") return false;
    if (/^[+-]?\d+(\.\d+)?$/.test(raw)) return Number(raw);
    return raw;
  };
  const setPath = (o, k, v) => {
    const parts = k.split(".");
    let t = o;
    for (const p of parts.slice(0, -1)) t = (t[p] = t[p] || {});
    t[parts[parts.length - 1]] = v;
  };
  while (i < src.length) {
    ws(true);
    if (i >= src.length) break;
    if (peek() === "[") {
      const e = src.indexOf("]", i);
      const name = src.slice(i + 1, e).trim();
      i = e + 1;
      table = root;
      for (const p of name.split(".")) table = (table[p] = table[p] || {});
      continue;
    }
    const k = key();
    if (!k) { while (i < src.length && src[i] !== "\n") i++; continue; }
    ws(false);
    if (peek() !== "=") { while (i < src.length && src[i] !== "\n") i++; continue; }
    i++;
    setPath(table, k, value());
  }
  return root.Presentation || null;
}

// ------------------------------------------------------------------ ontology access
class Ontology {
  constructor(app) {
    this.app = app;
    this.own = new Map();      // universal name -> own Presentation (null if none)
    this.resolved = new Map(); // entity path -> resolved info
  }
  invalidate() { this.own.clear(); this.resolved.clear(); }
  file(name) {
    const f = this.app.vault.getAbstractFileByPath(ENTITY_ROOT + name + ".md")
      || this.app.metadataCache.getFirstLinkpathDest(name, "");
    return f instanceof obsidian.TFile ? f : null;
  }
  fm(file) { return (file && this.app.metadataCache.getFileCache(file)?.frontmatter) || {}; }
  async ownPresentation(name) {
    if (this.own.has(name)) return this.own.get(name);
    const f = this.file(name);
    let p = null;
    if (f) {
      try { p = parsePresentation(await this.app.vault.cachedRead(f)); }
      catch (e) { console.warn("[khora canvas] cannot parse [Presentation] of", name, e); }
    }
    this.own.set(name, p);
    return p;
  }
  // is_a chain with depth; each entry {name, depth, chainLen}
  chain(file) {
    const seen = new Map();
    const walk = (f, depth) => {
      for (const l of arr(this.fm(f).relationships__is_a)) {
        const n = linkName(l);
        if (!n || (seen.has(n) && seen.get(n).depth <= depth)) continue;
        seen.set(n, { name: n, depth });
        const pf = this.file(n);
        if (pf && depth < 12) walk(pf, depth + 1);
      }
    };
    walk(file, 1);
    const len = n => { // length of a type's own chain to the root (specificity)
      let best = 0;
      const f = this.file(n);
      for (const l of arr(this.fm(f).relationships__is_a)) {
        const p = linkName(l);
        if (p && p !== n) best = Math.max(best, 1 + (seen.has(p) || this.file(p) ? len(p) : 0));
      }
      return best;
    };
    const list = [...seen.values()].map(e => ({ ...e, chainLen: len(e.name) }));
    list.sort((a, b) => a.depth - b.depth || b.chainLen - a.chainLen);
    return list;
  }
  async presentationFor(file) {
    const types = this.chain(file);
    if (this.fm(file).identity__type === "universal") types.unshift({ name: file.basename, depth: 0, chainLen: 99 });
    const merged = { rules: [], place: {}, zoom: {} };
    // farthest first, nearer overrides
    for (const t of [...types].reverse()) {
      const p = await this.ownPresentation(t.name);
      if (!p) continue;
      for (const [k, v] of Object.entries(p)) {
        if (k === "rules") merged.rules.push(...arr(v));
        else if ((k === "place" || k === "zoom") && typeof v === "object") Object.assign(merged[k], v);
        else merged[k] = v;
      }
    }
    const named = types.find(t => t.name !== "BaseEntity v1.0.0" && t.name !== "Process Instance v1.0.0") || types[0];
    return { presentation: merged, types: types.map(t => t.name), type: named ? named.name : null };
  }
  async resolve(file) {
    if (!file) return null;
    const key = file.path + "@" + file.stat.mtime;
    if (this.resolved.has(key)) return this.resolved.get(key);
    const r = { file, fm: this.fm(file), ...(await this.presentationFor(file)) };
    this.resolved.set(key, r);
    return r;
  }
}

// ------------------------------------------------------------------ rules (conditional formats)
// when = "key == value" | "key != value" | "key" (truthy) | "!key" | "key < today" | "key > today"
function evalRule(when, fm) {
  const m = /^\s*(!?)([\w.]+)\s*(==|!=|<|>)?\s*(.*?)\s*$/.exec(when || "");
  if (!m) return false;
  const [, neg, k, op, rhs] = m;
  const v = fm[k];
  if (!op) return neg ? !v : !!v;
  const val = Array.isArray(v) ? v.map(linkName) : [v == null ? "" : linkName(v)];
  if (op === "==") return val.includes(rhs);
  if (op === "!=") return !val.includes(rhs);
  const today = new Date().toISOString().slice(0, 10);
  const r = rhs === "today" ? today : rhs;
  return v != null && (op === "<" ? String(v) < r : String(v) > r);
}
function decorate(el, info) {
  if (!el || !info) return;
  const p = info.presentation;
  el.classList.add("khora-entity");
  el.dataset.khoraEntity = info.file.basename;
  el.dataset.khoraType = info.type ? slug(info.type) : "";
  el.dataset.khoraIs = info.types.map(slug).join(" ");
  for (const k of arr(p.expose)) {
    const v = info.fm[k];
    const attr = "khora" + k.replace(/^(properties|identity|relationships)__/, "").replace(/(^|_)(\w)/g, (_, __, c) => c.toUpperCase());
    if (v == null) delete el.dataset[attr];
    else el.dataset[attr] = arr(v).map(linkName).join(" ");
  }
  for (const c of [...el.classList]) if (c.startsWith("k-rule-")) el.classList.remove(c);
  for (const r of p.rules) if (r && r.class && evalRule(r.when, info.fm)) el.classList.add("k-rule-" + r.class);
  if (p.shape) el.dataset.khoraShape = p.shape;
  // badge = what kind of thing this is, shown on the card (e.g. "◈ Feature"); accent = the kind's colour
  if (p.badge) el.dataset.khoraBadge = p.badge; else delete el.dataset.khoraBadge;
  if (p.accent) el.style.setProperty("--k-accent", p.accent); else el.style.removeProperty("--k-accent");
  // zoom behaviour: far = hidden | title, mid = title | card (CSS reads these)
  el.dataset.khoraFar = p.zoom.far || "hidden";
  el.dataset.khoraMid = p.zoom.mid || "card";
}
// A canvas may restyle a card on top of its type's look (`shape:`, `far:`, `mid:` lines in the khora block),
// like a more specific CSS rule: the type says how its instances look everywhere, the canvas says how here.
function withOverrides(info, o) {
  if (!info || !o || (!o.shape && !o.far && !o.mid)) return info;
  const p = Object.assign({}, info.presentation, { zoom: Object.assign({}, info.presentation.zoom) });
  if (o.shape) p.shape = o.shape;
  if (o.far) p.zoom.far = o.far;
  if (o.mid) p.zoom.mid = o.mid;
  return Object.assign({}, info, { presentation: p });
}
// Far-zoom label: Obsidian unloads card contents when zoomed far out, so the label lives on the node itself.
function farLabel(nodeEl, info) {
  if (!nodeEl) return;
  let lab = nodeEl.querySelector(":scope > .k-far-label");
  if ((info.presentation.zoom.far || "hidden") !== "title") { if (lab) lab.remove(); return; }
  if (!lab) { lab = document.createElement("div"); lab.className = "k-far-label"; nodeEl.appendChild(lab); }
  const fm = info.fm;
  const sub = [fm.properties__current_phase, fm.properties__stage, fm.properties__kind, fm.properties__status]
    .filter(Boolean).map(linkName).map(s => s.replace(/ v\d+\.\d+\.\d+$/, ""))[0] || "";
  lab.innerHTML = `<b>${esc(info.file.basename)}</b>${sub ? `<span>${esc(sub)}</span>` : ""}`;
}

// First prose paragraph of a note (skips frontmatter, headings, code, tables, the title line); plain text.
function gistOf(content, n) {
  const body = content.replace(/^---\n[\s\S]*?\n---\n?/, "").replace(/```[\s\S]*?```/g, "");
  for (const para of body.split(/\n\s*\n/)) {
    const t = para.trim();
    if (!t || /^(#|\||>|!\[|<)/.test(t) || /^[-*] \[[ x]\]/.test(t)) continue;
    const plain = t.replace(/^[-*] /gm, "").replace(/\[\[([^\]|]+)\|([^\]]+)\]\]/g, "$2").replace(/\[\[([^\]]+)\]\]/g, "$1")
      .replace(/\*\*|__|\*|`/g, "").replace(/\s+/g, " ");
    return plain.length > n ? plain.slice(0, n - 1).replace(/\s\S*$/, "") + "…" : plain;
  }
  return "";
}

// ------------------------------------------------------------------ visual primitives handed to components
const h = {
  esc,
  link: (target, label) => {
    const n = linkName(target);
    const p = n.endsWith(".md") ? n : ENTITY_ROOT + n + ".md";
    return `<a class="internal-link" data-href="${esc(p)}" href="${esc(p)}">${esc(label || n.replace(/\.md$/, "").split("/").pop())}</a>`;
  },
  chip: (label, on, tone) => `<span class="k-chip${on ? " is-on" : ""}${tone ? " tone-" + tone : ""}">${esc(label)}</span>`,
  stat: (n, label, warn) => `<div class="k-stat${warn ? " is-warn" : ""}"><b>${n}</b><span>${esc(label)}</span></div>`,
  stats: items => `<div class="k-stats">${items.join("")}</div>`,
  track: (steps, current) => {
    const ci = steps.findIndex(s => String(current || "").startsWith(s));
    return `<div class="k-track">${steps.map((s, i) => `<span class="${i < ci ? "is-done" : i === ci ? "is-on" : ""}" title="${esc(s)}">${esc(s)}</span>`).join("")}</div>`;
  },
  bar: (value, max, tone) => {
    const pct = max ? Math.max(0, Math.min(100, (value / max) * 100)) : 0;
    return `<div class="k-bar${tone ? " tone-" + tone : ""}"><i style="width:${pct}%"></i></div>`;
  },
  spark: (values, w = 120, hh = 24) => {
    if (!values.length) return "";
    const mx = Math.max(1, ...values);
    const pts = values.map((v, i) => `${(i / Math.max(1, values.length - 1)) * w},${hh - (v / mx) * (hh - 2) - 1}`).join(" ");
    return `<svg class="k-spark" width="${w}" height="${hh}" viewBox="0 0 ${w} ${hh}"><polyline points="${pts}" fill="none" stroke="currentColor" stroke-width="1.5"/></svg>`;
  },
  meta: parts => `<div class="k-meta">${parts.filter(Boolean).join(" · ")}</div>`,
  title: (target, extra) => `<div class="k-title">${h.link(target)}${extra ? `<span class="k-title-extra">${extra}</span>` : ""}</div>`,
  near: html => `<div class="k-near">${html}</div>`, // hidden below the near zoom level
  date: d => !d ? "" : (d.toFormat ? d.toFormat("yyyy-MM-dd") : String(d).slice(0, 10)),
  arr, name: linkName,
};

// ------------------------------------------------------------------ components
class Components {
  constructor(app) { this.app = app; this.cache = new Map(); }
  invalidate() { this.cache.clear(); }
  async get(name) {
    const p = `${COMPONENTS}/${name}.js`;
    const f = this.app.vault.getAbstractFileByPath(p);
    if (!(f instanceof obsidian.TFile)) return null;
    const c = this.cache.get(p);
    if (c && c.mtime === f.stat.mtime) return c.fn;
    const src = await this.app.vault.cachedRead(f);
    const AsyncFunction = Object.getPrototypeOf(async function () {}).constructor;
    const fn = new AsyncFunction("ctx", "dv", "h", "input", src);
    this.cache.set(p, { mtime: f.stat.mtime, fn });
    return fn;
  }
}

// ------------------------------------------------------------------ the extension
class CanvasExtension {
  constructor(plugin) {
    this.plugin = plugin;
    this.app = plugin.app;
    this.onto = new Ontology(this.app);
    this.comps = new Components(this.app);
    this.blocks = new Set();
    this.canvasState = new WeakMap();
  }
  dv() { return this.app.plugins?.plugins?.dataview?.api || null; }

  load() {
    const p = this.plugin;
    p.registerMarkdownCodeBlockProcessor("khora", (src, el, ctx) => this.block(src, el, ctx));
    const refresh = obsidian.debounce(() => this.refreshAll(), 700, true);
    p.registerEvent(this.app.metadataCache.on("changed", f => {
      if (this.onto.fm(f).identity__type === "universal") this.onto.invalidate();
      else this.onto.resolved.clear();
      refresh();
    }));
    p.registerEvent(this.app.vault.on("modify", f => {
      if (f.path.startsWith(COMPONENTS + "/")) { this.comps.invalidate(); refresh(); }
      if (f.path.endsWith(".khora.json")) refresh();
    }));
    p.registerInterval(window.setInterval(() => this.tick(), 300));
    p.addCommand({ id: "presentation", name: "Khora: write resolved presentation of every type (queue)", callback: () => this.presentationQueue() });
    p.addCommand({ id: "canvas-snapshot", name: "Khora: capture pending canvas snapshots (queue)", callback: () => this.snapshotQueue() });
    p.addCommand({ id: "canvas-refresh", name: "Khora: refresh canvas decorations and components", callback: () => { this.onto.invalidate(); this.comps.invalidate(); this.refreshAll(); } });
  }

  // ---- ```khora blocks
  parseBlock(src) {
    const o = {};
    for (const line of src.split("\n")) {
      const m = /^\s*(\w+)\s*:\s*(.*)$/.exec(line);
      if (!m) continue;
      let v = m[2].trim();
      if (m[1] === "input") { try { v = JSON.parse(v); } catch (e) { v = {}; } }
      o[m[1]] = v;
    }
    return o;
  }
  block(src, el, ctx) {
    const child = new obsidian.MarkdownRenderChild(el);
    const entry = { el, spec: this.parseBlock(src), sourcePath: ctx.sourcePath };
    child.onload = () => this.blocks.add(entry);
    child.onunload = () => this.blocks.delete(entry);
    ctx.addChild(child);
    this.blocks.add(entry);
    return this.renderBlock(entry);
  }
  async renderBlock(entry) {
    const { el, spec } = entry;
    const dv = this.dv();
    try {
      let info = null, name = spec.view, input = spec.input || {};
      if (spec.card) {
        const f = this.onto.file(linkName(spec.card));
        if (!f) { el.innerHTML = `<div class="k-missing">⚠ not in the vault: ${esc(spec.card)}</div>`; return; }
        info = withOverrides(await this.onto.resolve(f), spec);
        name = spec.component || info.presentation.component || "entity";
      }
      const fn = await this.comps.get(name);
      if (!fn) { el.innerHTML = `<div class="k-missing">⚠ no component ${esc(name)}</div>`; return; }
      const root = document.createElement("div");
      root.className = "khora-component k-c-" + slug(name);
      // an entity shown through its own type's look gets that type's decoration; shown as something else
      // (e.g. a universal as a type bubble) it must not inherit instance rules
      if (info && !spec.component) decorate(root, info);
      const ctx = {
        el: root, app: this.app, entity: info && info.file.basename, info,
        page: info && dv ? dv.page(info.file.path) : null,
        presentation: info ? info.presentation : {}, ontology: this.onto,
        read: () => info ? this.app.vault.cachedRead(info.file) : Promise.resolve(""),
        gist: async (n = 220) => info ? gistOf(await this.app.vault.cachedRead(info.file), n) : "",
        resolveName: async n => { const f = this.onto.file(linkName(n)); return f ? this.onto.resolve(f) : null; },
      };
      const html = await fn(ctx, dv, h, input);
      if (typeof html === "string") root.innerHTML = html;
      el.replaceChildren(root);
    } catch (e) {
      console.error("[khora canvas] component failed", spec, e);
      el.innerHTML = `<div class="k-missing">⚠ ${esc(e.message)}</div>`;
    }
  }
  refreshAll() {
    for (const b of this.blocks) if (b.el.isConnected) this.renderBlock(b); else this.blocks.delete(b);
    for (const leaf of this.app.workspace.getLeavesOfType("canvas")) {
      const st = this.canvasState.get(leaf.view);
      if (st) st.dirty = true;
    }
  }

  // ---- canvases
  tick() {
    for (const leaf of this.app.workspace.getLeavesOfType("canvas")) {
      const view = leaf.view, canvas = view && view.canvas;
      if (!canvas || !canvas.wrapperEl) continue;
      let st = this.canvasState.get(view);
      if (!st) { st = { dirty: true, size: -1, scale: -1, sidecar: null, sidecarMtime: -1 }; this.canvasState.set(view, st); }
      const scale = typeof canvas.scale === "number" ? canvas.scale : Math.pow(2, canvas.zoom || 0);
      if (scale !== st.scale) {
        st.scale = scale;
        const z = scale < ZOOM_FAR ? "far" : scale < ZOOM_MID ? "mid" : "near";
        canvas.wrapperEl.dataset.khoraZoom = z;
        canvas.wrapperEl.style.setProperty("--khora-inv-scale", String(Math.min(8, Math.max(1, 1 / scale))));
      }
      this.focus(canvas, st);
      const size = canvas.nodes ? canvas.nodes.size : 0;
      // Obsidian renders group labels (and card contents) only once they scroll into view: re-decorate after the
      // viewport settles, and retry while some labels are still missing.
      const vp = `${Math.round(canvas.tx || 0)},${Math.round(canvas.ty || 0)},${scale}`;
      if (vp !== st.vp) { st.vp = vp; st.vpAt = Date.now(); st.vpPending = true; }
      if (st.vpPending && Date.now() - st.vpAt > 400) { st.vpPending = false; st.dirty = true; }
      if ((st.dirty || size !== st.size) && !st.busy) {
        st.dirty = false; st.size = size; st.busy = true;
        this.decorateCanvas(view, canvas, st)
          .then(missing => { if (missing && (st.retries = (st.retries || 0) + 1) < 20) st.dirty = true; else if (!missing) st.retries = 0; })
          .catch(e => console.error("[khora canvas] decorate failed", e))
          .finally(() => { st.busy = false; });
      }
    }
  }
  // ---- focus: one selected card brings its neighbours forward and the rest recedes.
  // Neighbours are cards joined by an edge on the canvas, and cards whose entity links to or from the selected
  // entity in frontmatter (relationships the canvas does not draw). CSS does the rest (.khora-focus, .k-*).
  focus(canvas, st) {
    const sel = canvas.selection ? [...canvas.selection] : [];
    const node = sel.length === 1 && sel[0].nodeEl && !sel[0].from ? sel[0] : null;
    const key = node ? node.id + "|" + (canvas.edges ? canvas.edges.size : 0) + "|" + (canvas.nodes ? canvas.nodes.size : 0) : "";
    if (key === st.focusKey) return;
    st.focusKey = key;
    const wrap = canvas.wrapperEl;
    for (const el of wrap.querySelectorAll(".k-focus, .k-near, .k-hot"))
      el.classList.remove("k-focus", "k-near", "k-hot");
    if (!node) { wrap.classList.remove("khora-focus"); return; }
    const near = new Set();
    const edgeEls = e => [e.lineGroupEl, e.lineEndGroupEl, e.labelElement && e.labelElement.wrapperEl, e.path && e.path.display];
    for (const e of (canvas.edges ? canvas.edges.values() : [])) {
      const a = e.from && e.from.node, b = e.to && e.to.node;
      if (a !== node && b !== node) continue;
      near.add(a === node ? b : a);
      for (const el of edgeEls(e)) if (el && el.classList) el.classList.add("k-hot");
    }
    // relationships in the notes, both directions, between entities shown on this canvas
    const nameOf = n => { const d = n.getData ? n.getData() : {}; const f = this.entityOfNode(d); return f && f.basename; };
    const me = nameOf(node);
    if (me) {
      const links = f => Object.entries(this.onto.fm(f)).filter(([k]) => k.startsWith("relationships__") && k !== "relationships__is_a")
        .flatMap(([, v]) => arr(v).map(linkName));
      const mine = new Set(links(this.onto.file(me) || {}));
      for (const n of canvas.nodes.values()) {
        if (n === node || near.has(n)) continue;
        const other = nameOf(n);
        if (!other) continue;
        if (mine.has(other) || links(this.onto.file(other) || {}).includes(me)) near.add(n);
      }
    }
    node.nodeEl.classList.add("k-focus");
    for (const n of near) if (n && n.nodeEl) n.nodeEl.classList.add("k-near");
    wrap.classList.add("khora-focus");
  }
  async sidecar(view, st) {
    const f = view.file;
    if (!f) return {};
    const p = f.path.replace(/\.canvas$/, ".khora.json");
    const sf = this.app.vault.getAbstractFileByPath(p);
    if (!(sf instanceof obsidian.TFile)) return {};
    if (sf.stat.mtime !== st.sidecarMtime) {
      try { st.sidecar = JSON.parse(await this.app.vault.cachedRead(sf)); } catch (e) { st.sidecar = {}; }
      st.sidecarMtime = sf.stat.mtime;
    }
    return st.sidecar || {};
  }
  entityOfNode(d) {
    if (d.type === "file" && d.file) return this.onto.file(d.file.replace(/\.md$/, "").split("/").pop()) || this.app.vault.getAbstractFileByPath(d.file);
    if (d.type === "text" && d.text) {
      const m = /```khora\s*\n[\s\S]*?^\s*card\s*:\s*(.+)$/m.exec(d.text);
      if (m) return this.onto.file(linkName(m[1]));
    }
    return null;
  }
  async decorateCanvas(view, canvas, st) {
    const side = await this.sidecar(view, st);
    const groups = [], members = [];
    for (const node of canvas.nodes.values()) {
      const d = node.getData ? node.getData() : {};
      if (d.type === "group") { groups.push({ node, d }); continue; }
      const f = this.entityOfNode(d);
      // a type shown as a type (component: type) is a bubble of the ontology, not an instance card
      if (f instanceof obsidian.TFile && /^\s*component\s*:\s*type\s*$/m.test(d.text || "") && node.nodeEl) {
        const fm = this.onto.fm(f);
        const el = node.nodeEl;
        el.classList.remove("khora-entity");
        el.classList.add("khora-typenode");
        el.dataset.khoraTypeName = slug(f.basename);
        // kit types are purple; the system model's types (in_context_of System Model) get their own colour
        el.dataset.khoraOrigin = arr(fm.relationships__in_context_of).map(linkName).includes("System Model") ? "model" : "khora";
        let lab = el.querySelector(":scope > .k-far-label");
        if (!lab) { lab = document.createElement("div"); lab.className = "k-far-label"; el.appendChild(lab); }
        lab.innerHTML = `<b>${esc(f.basename.replace(/ v\d+\.\d+\.\d+$/, ""))}</b>`;
        continue;
      }
      if (f instanceof obsidian.TFile) {
        const blk = d.type === "text" ? (/```khora\s*\n([\s\S]*?)```/.exec(d.text || "") || [])[1] : "";
        const info = withOverrides(await this.onto.resolve(f), blk ? this.parseBlock(blk) : null);
        decorate(node.nodeEl, info);
        farLabel(node.nodeEl, info);
        members.push({ d, info });
      } else if (node.nodeEl) {
        node.nodeEl.classList.remove("khora-entity");
        if (/^g-/.test(d.id || "") && /Reading ·/.test(d.text || "")) node.nodeEl.dataset.khoraRole = "reading";
      }
    }
    const dv = this.dv();
    let missing = 0;
    for (const { node, d } of groups) {
      const inside = members.filter(m => {
        const cx = m.d.x + m.d.width / 2, cy = m.d.y + m.d.height / 2;
        return cx > d.x && cx < d.x + d.width && cy > d.y && cy < d.y + d.height;
      });
      const el = node.nodeEl;
      if (!el) continue;
      el.dataset.khoraCount = String(inside.length);
      // nesting depth: how many other groups contain this one (CSS scales outer labels more when zoomed out)
      const depth = groups.filter(o => o.d !== d && o.d.x <= d.x && o.d.y <= d.y &&
        o.d.x + o.d.width >= d.x + d.width && o.d.y + o.d.height >= d.y + d.height).length;
      el.dataset.khoraDepth = String(Math.min(depth, 3));
      const meta = (side.groups || {})[d.id];
      const label = node.labelEl || el.querySelector(".canvas-group-label");
      if (meta && meta.role) el.dataset.khoraRole = meta.role; else delete el.dataset.khoraRole;
      if (!label) { if (meta && meta.role) missing++; continue; }
      let badge = label.querySelector(".k-group-badge");
      if (!badge) { badge = document.createElement("span"); badge.className = "k-group-badge"; label.appendChild(badge); }
      let html = ""; // only groups with a role get a badge
      if (meta && meta.role) {
        const fn = await this.comps.get("group-" + meta.role);
        if (fn) {
          try {
            const r = await fn({ el: badge, app: this.app, group: d, members: inside.map(m => m.info), ontology: this.onto }, dv, h, meta.input || {});
            if (typeof r === "string") html = r;
          } catch (e) { html = "⚠"; console.error("[khora canvas] group component failed", meta, e); }
        }
      }
      badge.innerHTML = html;
    }
    // edges: width by weight, dash and data-kind by meaning (sidecar "edges")
    const em = side.edges || {};
    if (canvas.edges && Object.keys(em).length) {
      for (const edge of canvas.edges.values()) {
        const d = edge.getData ? edge.getData() : {};
        const meta = em[d.id];
        if (!meta) continue;
        const pathEl = edge.path && edge.path.display;
        if (!pathEl) { missing++; continue; }
        const w = Number(meta.w) || 1;
        const px = Math.min(12, 1.5 + 1.6 * Math.log2(1 + w));
        pathEl.style.strokeWidth = `calc(${px.toFixed(1)}px * var(--zoom-multiplier, 1))`;
        pathEl.style.strokeDasharray = (meta.dash || meta.kind === "is_a") ? `calc(10px * var(--zoom-multiplier, 1)) calc(7px * var(--zoom-multiplier, 1))` : "";
        const g = edge.lineGroupEl || pathEl.parentElement;
        if (g) { g.dataset.khoraKind = meta.kind || ""; g.dataset.khoraW = String(w); }
      }
    }
    return missing;
  }

  // ---- queue dirs (same root as the other khora queues; see .claude/scripts/khora-tmp)
  queueDirs(cmd) {
    const root = os.platform() === "win32" ? path.join(process.env.LOCALAPPDATA || os.tmpdir(), "Temp")
      : os.platform() === "darwin" ? os.tmpdir() : (process.env.TMPDIR || "/tmp");
    const base = path.join(root, "khora", cmd);
    const inDir = path.join(base, "in"), outDir = path.join(base, "out");
    fs.mkdirSync(inDir, { recursive: true }); fs.mkdirSync(outDir, { recursive: true });
    return { inDir, outDir };
  }

  // ---- queue: canvas snapshots, so agents can see what they render
  // Input  <tmp>/khora/canvas-snapshot/in/<id>.json:
  //   { "canvas": "dashboards/Loops.canvas", "width": 1600, "height": 1000, "settle": 2500,
  //     "shots": [ {"name": "fit"}, {"name": "brain", "node": "<node id>"}, {"name": "r", "bbox": [x0,y0,x1,y1]},
  //                {"name": "far", "scale": 0.2, "node": "<node id>"} ] }
  // Output <tmp>/khora/canvas-snapshot/out/<id>.json {success, value: {shots: [{name, path, zoom}]}} and
  //        <tmp>/khora/canvas-snapshot/out/<id>-<name>.png
  // The canvas opens in a separate pop-out window (never in the person's own tabs) and closes afterwards.
  async snapshotQueue() {
    const { inDir, outDir } = this.queueDirs("canvas-snapshot");
    const jobs = fs.readdirSync(inDir).filter(f => f.endsWith(".json"));
    for (const j of jobs) {
      const id = j.replace(/\.json$/, "");
      let value, error;
      try {
        const req = JSON.parse(fs.readFileSync(path.join(inDir, j), "utf-8"));
        value = await this.snapshot(req, id, outDir);
      } catch (e) { error = e.message; console.error("[khora canvas] snapshot failed", e); }
      fs.writeFileSync(path.join(outDir, id + ".json"), JSON.stringify({ id, success: !error, value, error }, null, 1));
      try { fs.unlinkSync(path.join(inDir, j)); } catch (e) { /* ignore */ }
    }
    return jobs.length;
  }
  async snapshot(req, id, outDir) {
    const file = this.app.vault.getAbstractFileByPath(req.canvas);
    if (!(file instanceof obsidian.TFile)) throw new Error("canvas not found: " + req.canvas);
    const electron = require("electron");
    const remote = electron.remote || (() => { try { return require("@electron/remote"); } catch (e) { return null; } })();
    if (!remote) throw new Error("electron remote is not available in this Obsidian build");
    const before = new Set(remote.BrowserWindow.getAllWindows().map(w => w.id));
    const width = req.width || 1600, height = req.height || 1000;
    const leaf = this.app.workspace.openPopoutLeaf({ size: { width, height } });
    const sleep = ms => new Promise(r => setTimeout(r, ms));
    try {
      await leaf.openFile(file, { active: false });
      let canvas = null;
      for (let t = 0; t < 50 && !(canvas && canvas.nodes && canvas.nodes.size); t++) { await sleep(100); canvas = leaf.view && leaf.view.canvas; }
      if (!canvas) throw new Error("canvas view did not load");
      const bw = remote.BrowserWindow.getAllWindows().find(w => !before.has(w.id));
      if (!bw) throw new Error("pop-out window not found");
      bw.setSize(width, height);
      const bboxOf = s => {
        if (s.bbox) return { minX: s.bbox[0], minY: s.bbox[1], maxX: s.bbox[2], maxY: s.bbox[3] };
        if (s.node) {
          const n = canvas.nodes.get(s.node);
          if (!n) throw new Error("node not on canvas: " + s.node);
          const d = n.getData();
          return { minX: d.x, minY: d.y, maxX: d.x + d.width, maxY: d.y + d.height };
        }
        return null;
      };
      const shots = [];
      // a shot may select a card first ("select": node id or entity name), to see the focus highlight
      const pick = sel => [...canvas.nodes.values()].find(n => {
        if (n.id === sel) return true;
        const d = n.getData ? n.getData() : {};
        const f = this.entityOfNode(d);
        return f && f.basename === sel;
      });
      for (const s of (req.shots && req.shots.length ? req.shots : [{ name: "fit" }])) {
        if (s.select) {
          const n = pick(s.select);
          if (!n) throw new Error("nothing to select: " + s.select);
          canvas.selectOnly(n);
        } else if (canvas.deselectAll) canvas.deselectAll();
        const bb = bboxOf(s);
        // Twice: a pop-out window still settling its size re-fits the canvas after the first zoom.
        for (let pass = 0; pass < 2; pass++) {
          if (bb) canvas.zoomToBbox(bb); else canvas.zoomToFit();
          if (typeof s.scale === "number" && canvas.setViewport) {
            const cx = bb ? (bb.minX + bb.maxX) / 2 : canvas.tx, cy = bb ? (bb.minY + bb.maxY) / 2 : canvas.ty;
            canvas.setViewport(cx, cy, Math.log2(s.scale));
          }
          await sleep(600);
        }
        canvas.requestFrame && canvas.requestFrame();
        await sleep(req.settle || 2500);
        const img = await bw.webContents.capturePage();
        const p = path.join(outDir, `${id}-${(s.name || "shot").replace(/[^\w-]+/g, "_")}.png`);
        fs.writeFileSync(p, img.toPNG());
        const scale = typeof canvas.scale === "number" ? canvas.scale : Math.pow(2, canvas.zoom || 0);
        const w = canvas.wrapperEl;
        shots.push({ name: s.name, path: p, scale: Math.round(scale * 1000) / 1000, zoom: w?.dataset.khoraZoom,
          focus: { selected: canvas.selection ? canvas.selection.size : null, on: !!w?.classList.contains("khora-focus"),
                   near: w ? w.querySelectorAll(".k-near").length : 0, hot: w ? w.querySelectorAll(".k-hot").length : 0 } });
      }
      // text read-out of what the groups say, so agents can check labels and badges without parsing pixels
      const groups = [];
      for (const node of canvas.nodes.values()) {
        const d = node.getData();
        if (d.type !== "group") continue;
        const el = node.nodeEl;
        groups.push({ id: d.id, label: d.label, role: el?.dataset.khoraRole || null, depth: el?.dataset.khoraDepth,
          members: el?.dataset.khoraCount, badge: el?.querySelector(".k-group-badge")?.textContent ?? null });
      }
      const entities = [...canvas.nodes.values()].filter(n => n.nodeEl?.classList.contains("khora-entity")).length;
      return { shots, groups, entities, nodes: canvas.nodes.size };
    } finally {
      leaf.detach();
    }
  }

  // ---- queue: resolved presentation for agents (render engine reads it)
  async presentationQueue() {
    const { inDir, outDir } = this.queueDirs("presentation");
    this.onto.invalidate();
    const jobs = fs.readdirSync(inDir).filter(f => f.endsWith(".json"));
    for (const j of jobs) {
      const id = j.replace(/\.json$/, "");
      let value = {}, error;
      try {
        for (const f of this.app.vault.getMarkdownFiles()) {
          if (!f.path.startsWith(ENTITY_ROOT) || this.onto.fm(f).identity__type !== "universal") continue;
          const r = await this.onto.resolve(f);
          value[f.basename] = { types: r.types, presentation: r.presentation, own: await this.onto.ownPresentation(f.basename) };
        }
      } catch (e) { error = e.message; }
      fs.writeFileSync(path.join(outDir, id + ".json"), JSON.stringify({ id, success: !error, value: error ? undefined : value, error }, null, 1));
      try { fs.unlinkSync(path.join(inDir, j)); } catch (e) { /* ignore */ }
    }
    return jobs.length;
  }
}

module.exports = {
  load(plugin, obsidianModule) {
    obsidian = obsidianModule;
    const ext = new CanvasExtension(plugin);
    ext.load();
    return ext;
  },
  parsePresentation, evalRule, // exported for tests
};
