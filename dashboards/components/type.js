// A type (universal) as a thing of the ontology: name, how many instances it has (through inheritance), and its
// declared keys with how often instances use them. Unused keys are dimmed; keys that link a type to itself show ↺.
const file = ctx.info.file, name = ctx.entity;
const toml = ((await ctx.read()).match(/```toml\s*\n([\s\S]*?)\n```/) || [, ""])[1];
const section = h => ((toml.split(new RegExp("^\\[" + h.replace(/[.()]/g, "\\$&") + "\\]\\s*$", "m"))[1] || "").split(/^\[/m)[0]);
const keysOf = h => [...section(h).matchAll(/^(\w+)\s*=/gm)].map(m => m[1]).filter(k => k !== "is_a");
const rels = keysOf("Metadata.Relationships"), props = keysOf("Metadata.Properties");
const onto = ctx.ontology;
const nm = l => !l ? "" : l.path ? l.path.split("/").pop().replace(/\.md$/, "") : h.name(l);
const pages = dv.pages('"blob"').where(p => p.identity__type === "particular");
const mine = [];
for (const p of pages) {
  const f = ctx.app.vault.getAbstractFileByPath(p.file.path);
  if (f && onto.chain(f).some(t => t.name === name)) mine.push(p);
}
const isMine = new Set(mine.map(p => p.file.name));
const use = k => mine.filter(p => h.arr(p[k]).length || (p[k] != null && p[k] !== "" && !Array.isArray(p[k]))).length;
const self = k => mine.reduce((s, p) => s + h.arr(p["relationships__" + k]).filter(l => isMine.has(nm(l))).length, 0);
const chip = (k, pre) => {
  const n = use(pre + k), loop = pre === "relationships__" ? self(k) : 0;
  return `<span class="k-key${n ? "" : " is-unused"}" title="${n} of ${mine.length} use it">${h.esc(k)}${n ? ` <b>${n}</b>` : ""}${loop ? ` ↺${loop}` : ""}</span>`;
};
const parents = h.arr(ctx.info.fm.relationships__is_a).map(h.name).filter(p => p !== name).map(p => p.replace(/ v\d+\.\d+\.\d+$/, ""));
const version = (name.match(/ (v\d+\.\d+\.\d+)$/) || [, ""])[1];
return `<div class="k-type">
<div class="k-type-name">${h.link(name, name.replace(/ v\d+\.\d+\.\d+$/, ""))}</div>
<div class="k-type-n"><b>${mine.length}</b> ${mine.length === 1 ? "instance" : "instances"}</div>
<div class="k-meta">${version}${parents.length ? " · is a " + h.esc(parents.join(", ")) : ""}</div>
${h.near(`${rels.length ? `<div class="k-keys">${rels.map(k => chip(k, "relationships__")).join("")}</div>` : ""}
${props.length ? `<div class="k-keys is-props">${props.map(k => chip(k, "properties__")).join("")}</div>` : ""}`)}
</div>`;
