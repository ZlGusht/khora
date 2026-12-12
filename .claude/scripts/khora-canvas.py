#!/usr/bin/env python3
"""
Layout engine for agent-authored canvases. Agents decide WHAT a canvas shows (see the
[[Render Canvas v1.0.0]] process and its per-canvas subtypes in blob/); this script only
does geometry: it turns a nested block spec into a non-overlapping Obsidian .canvas.

    khora-canvas spec <file.canvas>                print the canvas's Spec card (what the canvas must show)
    khora-canvas render <layout.json> <out.canvas> lay out agent-authored blocks into the canvas
    khora-canvas graph                             dump every entity's frontmatter as JSON (context helper)
    khora-canvas snapshot <file.canvas> [shots.json]  PNGs of the canvas, taken by the khora plugin (look before handing over)
    khora-canvas system-model [--columns|--fresh] [out]  lay out the System Model canvas from the graph (no agent
                                                   needed): a force layout flowing left to right, starting from the
                                                   cards' current positions (--fresh: from scratch); --columns: by kind

Every canvas carries its own Spec card (node id "spec"): purpose, what to show, how to gather
context, judgement, layout, triggers. Humans edit it on the canvas; the renderer never changes
it and places generated content to its right. A layout's optional "spec" field seeds the card
only when the canvas has none yet.

Layout (JSON):
{
  "spec": "markdown",                                optional; seeds the Spec card on first render
  "header": "markdown for the title card",          optional
  "rows": [ [block, block, ...], ... ],             rows stacked top->bottom, blocks left->right
  "edges": [ {"from": id, "to": id, "label": str, "color": str, "fromSide"/"toSide": "top"|"bottom"|"left"|"right" (optional)} ]
}
block = {
  "id": str, "label": str (draws a group box), "color": "1".."6",
  "layout": "stack" | "grid" | "row" | "hub" | "tree",
  "cards": [card | block, ...]      stack (vertical), row (horizontal), grid (with "columns"), tree (cards carry "parent")
  "center": card | block,           hub: the focal item
  "top"/"left"/"right"/"bottom": [card | block, ...]   hub: what surrounds it
}
card = {"id": str, "text": md} | {"id", "file": "blob/X.md"} | {"id", "live": "<view>", "input": {...}}
       optional "width", "height", "color"
A "live" card renders dashboards/views/<view>.js through dataviewjs (content updates without re-rendering).

Generated ids start with "g-"; nodes and edges a human added by hand are preserved on re-render.
"""
import datetime
import hashlib
import json
import math
import os
import re
import subprocess
import sys
import time
import uuid

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import khora_common  # noqa: E402

ENTITIES = "blob"
VIEWS = "dashboards/views"
CARD_W = 360
GAP = 40
PAD = 40          # inside a labelled group
LABEL_H = 30      # room for the group label
LIVE_H = {"loop-card": 330, "type-count": 150}


# ------------------------------------------------------------------ helpers
def gid(*parts):
    return "g-" + hashlib.sha1("|".join(str(p) for p in parts).encode("utf-8")).hexdigest()[:14]


def is_card(x):
    return any(k in x for k in ("text", "file", "live"))


def text_height(text, width):
    chars = max(20, int((width - 40) / 7.2))
    lines = 0
    in_table = False
    for raw in text.split("\n"):
        s = raw.strip()
        if s.startswith("```"):
            continue
        if s.startswith("#"):
            lines += 1.6
        elif s.startswith("|"):
            lines += 1.3
            in_table = True
        else:
            lines += max(1, math.ceil(len(s) / chars)) if s else 0.6
    return int(min(1400, max(80, 50 + lines * 24)))


def card_size(c):
    w = c.get("width", CARD_W)
    if "height" in c:
        return w, c["height"]
    if "live" in c:
        return w, LIVE_H.get(c["live"], 300)
    if "file" in c:
        return w, 400
    return w, text_height(c.get("text", ""), w)


# ------------------------------------------------------------------ measure
def measure(x):
    """Returns (w, h) of a card or block, caching layout data on the dict."""
    if is_card(x):
        x["_w"], x["_h"] = card_size(x)
        return x["_w"], x["_h"]
    lay = x.get("layout", "stack")
    inner_w = inner_h = 0
    if lay in ("stack", "row"):
        sizes = [measure(c) for c in x.get("cards", [])]
        if lay == "stack":
            inner_w = max([w for w, _ in sizes] or [0])
            inner_h = sum(h for _, h in sizes) + GAP * max(0, len(sizes) - 1)
        else:
            inner_w = sum(w for w, _ in sizes) + GAP * max(0, len(sizes) - 1)
            inner_h = max([h for _, h in sizes] or [0])
    elif lay == "grid":
        items = x.get("cards", [])
        n = max(1, x.get("columns", 2))
        sizes = [measure(c) for c in items]
        colw = [max([sizes[i][0] for i in range(j, len(sizes), n)] or [0]) for j in range(n)]
        rowh = [max(h for _, h in sizes[i:i + n]) for i in range(0, len(sizes), n)]
        x["_colw"], x["_rowh"] = colw, rowh
        inner_w = sum(colw) + GAP * (len([c for c in colw if c]) - 1) if items else 0
        inner_h = sum(rowh) + GAP * max(0, len(rowh) - 1)
    elif lay == "tree":
        items = x.get("cards", [])
        for c in items:
            measure(c)
        x["_tree"] = tree_positions(items, float(x.get("row_gap", GAP * 2)))
        inner_w = max([px + c["_w"] for c, (px, py) in zip(items, x["_tree"])] or [0])
        inner_h = max([py + c["_h"] for c, (px, py) in zip(items, x["_tree"])] or [0])
    elif lay in ("graph", "force"):
        items = x.get("cards", [])
        for c in items:
            measure(c)
        x["_gpos"] = (graph_positions if lay == "graph" else force_positions)(x, items)
        inner_w = max([px + c["_w"] for c, (px, py) in zip(items, x["_gpos"])] or [0])
        inner_h = max([py + c["_h"] for c, (px, py) in zip(items, x["_gpos"])] or [0])
    elif lay == "hub":
        cw, ch = measure(x["center"])
        side = {}
        for s in ("top", "left", "right", "bottom"):
            sizes = [measure(c) for c in x.get(s, [])]
            if s in ("left", "right"):
                side[s] = (max([w for w, _ in sizes] or [0]), sum(h for _, h in sizes) + GAP * max(0, len(sizes) - 1))
            else:
                side[s] = (sum(w for w, _ in sizes) + GAP * max(0, len(sizes) - 1), max([h for _, h in sizes] or [0]))
        x["_side"] = side
        lw, rw = side["left"][0], side["right"][0]
        mid_w = lw + (GAP * 2 if lw else 0) + cw + (GAP * 2 if rw else 0) + rw
        mid_h = max(side["left"][1], ch, side["right"][1])
        x["_mid"] = (mid_w, mid_h)
        inner_w = max(mid_w, side["top"][0], side["bottom"][0])
        th, bh = side["top"][1], side["bottom"][1]
        inner_h = th + (GAP * 2 if th else 0) + mid_h + (GAP * 2 if bh else 0) + bh
    else:
        raise ValueError("unknown layout: " + lay)
    x["_iw"], x["_ih"] = inner_w, inner_h
    pad = PAD if x.get("label") else 0
    x["_w"] = inner_w + 2 * pad
    x["_h"] = inner_h + 2 * pad + (LABEL_H if x.get("label") else 0)
    return x["_w"], x["_h"]


def graph_positions(block, items):
    """Force-directed placement (Kamada-Kawai) + overlap removal. Returns top-left (x, y) per item."""
    import networkx as nx
    ids = [c.get("id") or c.get("entity") for c in items]
    G = nx.Graph()
    G.add_nodes_from(ids)
    for l in block.get("links", []):
        if l["from"] in G and l["to"] in G and l["from"] != l["to"]:
            G.add_edge(l["from"], l["to"], dist=float(l.get("len", 1.0)))
    if len(ids) > 1 and not nx.is_connected(G):
        # Kamada-Kawai flings disconnected parts apart: lay out each part on its own, then shelf-pack them,
        # largest first, rows no wider than the largest part (or 2600)
        parts = sorted(nx.connected_components(G), key=len, reverse=True)
        byid = dict(zip(ids, items))
        placed, boxes = {}, []
        for comp in parts:
            sub = [byid[i] for i in ids if i in comp]
            sb = dict(block, links=[l for l in block.get("links", []) if l["from"] in comp and l["to"] in comp])
            ps = graph_positions(sb, sub)
            w = max(x + c["_w"] for (x, _), c in zip(ps, sub))
            h = max(y + c["_h"] for (_, y), c in zip(ps, sub))
            boxes.append((sub, ps, w, h))
        m = float(block.get("margin", 70)) * 2
        limit = max(boxes[0][2], 2600)
        x = y = row_h = 0.0
        for sub, ps, w, h in boxes:
            if x > 0 and x + w > limit:
                x, y, row_h = 0.0, y + row_h + m, 0.0
            for (px, py), c in zip(ps, sub):
                placed[c.get("id") or c.get("entity")] = (px + x, py + y)
            x += w + m
            row_h = max(row_h, h)
        return [placed[i] for i in ids]
    if len(ids) == 1:
        pos = {ids[0]: (0.0, 0.0)}
    else:
        pos = nx.kamada_kawai_layout(G, weight="dist")
    L = float(block.get("edge_len", 520))
    linked = [(a, b) for a, b in G.edges()]
    if linked:
        mean = sum(math.dist(pos[a], pos[b]) for a, b in linked) / len(linked) or 1.0
    else:
        mean = 1.0
    f = L / mean
    cx = {i: [pos[i][0] * f, pos[i][1] * f] for i in ids}
    size = {i: (c["_w"], c["_h"]) for i, c in zip(ids, items)}
    m = float(block.get("margin", 70))
    for _ in range(400):  # push apart until no two boxes (plus margin) overlap
        moved = False
        for i in range(len(ids)):
            for j in range(i + 1, len(ids)):
                a, b = ids[i], ids[j]
                dx, dy = cx[b][0] - cx[a][0], cx[b][1] - cx[a][1]
                ox = (size[a][0] + size[b][0]) / 2 + m - abs(dx)
                oy = (size[a][1] + size[b][1]) / 2 + m - abs(dy)
                if ox > 0 and oy > 0:
                    moved = True
                    if ox < oy:
                        sgn = 1 if dx >= 0 else -1
                        cx[a][0] -= sgn * ox / 2
                        cx[b][0] += sgn * ox / 2
                    else:
                        sgn = 1 if dy >= 0 else -1
                        cx[a][1] -= sgn * oy / 2
                        cx[b][1] += sgn * oy / 2
        if not moved:
            break
    x0 = min(cx[i][0] - size[i][0] / 2 for i in ids)
    y0 = min(cx[i][1] - size[i][1] / 2 for i in ids)
    return [(cx[i][0] - size[i][0] / 2 - x0, cx[i][1] - size[i][1] / 2 - y0) for i in ids]


def force_positions(block, items):
    """Force simulation with a left-to-right flow. Returns top-left (x, y) per item.

    Forces (Fruchterman-Reingold, k = "edge_len"): every pair of cards repels, every link pulls its ends
    together, scaled by its optional "weight" (default 1; above 1 holds the ends closer, below 1 lets them
    drift); a link with "flow": true also pushes its target to the right of its source, at least
    "flow_gap" * k. A weak gravity keeps the whole compact. The step size cools over "iterations".
    Cards keep a size: after the simulation, overlapping cards (plus "margin") are pushed apart.

    Warm start: block "prev" maps card id -> previous centre [x, y] (e.g. read from the canvas being
    re-rendered, which includes cards a person dragged). Cards with a previous centre start there and the
    simulation runs cooler, so a re-render moves things a little instead of reshuffling. New cards start
    beside what they link to. Without any previous centre, the start is Kamada-Kawai shifted by flow depth.
    """
    ids = [c.get("id") or c.get("entity") for c in items]
    if not ids:
        return []
    size = {i: (c["_w"], c["_h"]) for i, c in zip(ids, items)}
    k = float(block.get("edge_len", 650))
    margin = float(block.get("margin", 120))
    flow_gap = float(block.get("flow_gap", 0.9)) * k
    links = [l for l in block.get("links", []) if l["from"] in size and l["to"] in size and l["from"] != l["to"]]
    nbrs = {i: [] for i in ids}
    for l in links:
        nbrs[l["from"]].append(l["to"])
        nbrs[l["to"]].append(l["from"])
    prev = {i: list(map(float, p)) for i, p in (block.get("prev") or {}).items() if i in size}

    # flow depth: longest chain of flow links ending at a card (cycles are cut by the visit guard)
    into = {i: [l["from"] for l in links if l.get("flow") and l["to"] == i] for i in ids}
    depth = {}
    def dep(i, seen=()):
        if i in depth:
            return depth[i]
        d = 0 if not into[i] or i in seen else 1 + max(dep(j, seen + (i,)) for j in into[i])
        depth[i] = d
        return d
    for i in ids:
        dep(i)

    pos = {}
    if prev:
        pos.update(prev)
        for _ in range(len(ids)):   # place new cards beside placed neighbours, repeatedly
            for i in ids:
                if i in pos:
                    continue
                near = [pos[j] for j in nbrs[i] if j in pos]
                if near:
                    x = sum(p[0] for p in near) / len(near)
                    y = sum(p[1] for p in near) / len(near)
                    pos[i] = [x + (depth[i] - min(depth[j] for j in nbrs[i] if j in pos)) * k * 0.5,
                              y + k * 0.4 * (1 + ids.index(i) % 3)]
        cx = sum(p[0] for p in pos.values()) / len(pos)
        cy = sum(p[1] for p in pos.values()) / len(pos)
        for n, i in enumerate(ids):
            pos.setdefault(i, [cx + k * (n % 5), cy + k * 2])
        temp0 = k * 0.25
    else:
        import networkx as nx
        G = nx.Graph()
        G.add_nodes_from(ids)
        G.add_edges_from((l["from"], l["to"]) for l in links)
        kk = nx.kamada_kawai_layout(G) if len(ids) > 1 else {ids[0]: (0.0, 0.0)}
        pos = {i: [kk[i][0] * k + depth[i] * k * 1.4, kk[i][1] * k * 2.5] for i in ids}
        temp0 = k
    iters = int(block.get("iterations", 500))
    gravity = float(block.get("gravity", 0.05))
    gravity_y = float(block.get("gravity_y", gravity))   # stronger than gravity: a wider, flatter picture
    reach = float(block.get("reach", 3.0)) * k
    repel = float(block.get("repel", 1.0))   # below 1: cards settle closer together
    flow_links = [l for l in links if l.get("flow")]
    for it in range(iters):
        temp = temp0 * (1 - it / iters) + 1.0
        disp = {i: [0.0, 0.0] for i in ids}
        for a_i in range(len(ids)):
            a = ids[a_i]
            for b in ids[a_i + 1:]:
                dx, dy = pos[a][0] - pos[b][0], pos[a][1] - pos[b][1]
                d = math.hypot(dx, dy) or 0.01
                if d > reach:
                    continue
                f = repel * k * k / d
                disp[a][0] += dx / d * f; disp[a][1] += dy / d * f
                disp[b][0] -= dx / d * f; disp[b][1] -= dy / d * f
        for l in links:
            a, b = l["from"], l["to"]
            dx, dy = pos[b][0] - pos[a][0], pos[b][1] - pos[a][1]
            d = math.hypot(dx, dy) or 0.01
            f = float(l.get("weight", 1.0)) * d * d / k
            disp[a][0] += dx / d * f; disp[a][1] += dy / d * f
            disp[b][0] -= dx / d * f; disp[b][1] -= dy / d * f
        mx = sum(p[0] for p in pos.values()) / len(ids)
        my = sum(p[1] for p in pos.values()) / len(ids)
        for i in ids:
            disp[i][0] -= (pos[i][0] - mx) * gravity * k / 100
            disp[i][1] -= (pos[i][1] - my) * gravity_y * k / 100
            d = math.hypot(*disp[i]) or 0.01
            step = min(d, temp)
            pos[i][0] += disp[i][0] / d * step
            pos[i][1] += disp[i][1] / d * step
        for l in flow_links:   # direction as a constraint: a flow target sits at least flow_gap right of its source
            a, b = l["from"], l["to"]
            v = flow_gap - (pos[b][0] - pos[a][0])
            if v > 0:
                pos[a][0] -= v * 0.35; pos[b][0] += v * 0.35
    for _ in range(600):  # cards have a size: push apart until no two boxes (plus margin) overlap
        moved = False
        for a_i in range(len(ids)):
            a = ids[a_i]
            for b in ids[a_i + 1:]:
                dx, dy = pos[b][0] - pos[a][0], pos[b][1] - pos[a][1]
                ox = (size[a][0] + size[b][0]) / 2 + margin - abs(dx)
                oy = (size[a][1] + size[b][1]) / 2 + margin - abs(dy)
                if ox > 0 and oy > 0:
                    moved = True
                    if oy < ox:
                        s = 1 if dy >= 0 else -1
                        pos[a][1] -= s * oy / 2; pos[b][1] += s * oy / 2
                    else:
                        s = 1 if dx >= 0 else -1
                        pos[a][0] -= s * ox / 2; pos[b][0] += s * ox / 2
        if not moved:
            break
    x0 = min(pos[i][0] - size[i][0] / 2 for i in ids)
    y0 = min(pos[i][1] - size[i][1] / 2 for i in ids)
    return [(pos[i][0] - size[i][0] / 2 - x0, pos[i][1] - size[i][1] / 2 - y0) for i in ids]


def tree_positions(items, row_gap=GAP * 2):
    """Top-down tidy tree over cards that name a "parent" (an id of another card in the same block).
    "row_gap" on the block sets the space between levels; wide trees need more, so lines do not graze cards."""
    ids = {c["id"]: c for c in items}
    kids = {}
    roots = []
    for c in items:
        p = c.get("parent")
        if p in ids:
            kids.setdefault(p, []).append(c)
        else:
            roots.append(c)
    width, pos = {}, {}
    row_h = max([c["_h"] for c in items] or [0]) + row_gap

    def m(c):
        ks = kids.get(c["id"], [])
        width[c["id"]] = max(c["_w"], sum(m(k) for k in ks) + GAP * (len(ks) - 1)) if ks else c["_w"]
        return width[c["id"]]

    def p(c, x0, d):
        pos[c["id"]] = (x0 + (width[c["id"]] - c["_w"]) / 2, d * row_h)
        cx = x0
        for k in kids.get(c["id"], []):
            p(k, cx, d + 1)
            cx += width[k["id"]] + GAP

    x0 = 0
    for r in roots:
        m(r)
        p(r, x0, 0)
        x0 += width[r["id"]] + GAP
    return [pos[c["id"]] for c in items]


# ------------------------------------------------------------------ place
def place(x, ox, oy, out, centers):
    if is_card(x):
        n = {"id": gid("card", x["id"]), "x": int(ox), "y": int(oy), "width": int(x["_w"]), "height": int(x["_h"])}
        if "file" in x:
            n.update(type="file", file=x["file"])
        elif "live" in x:
            n.update(type="text", text="```dataviewjs\nawait dv.view(%s, %s)\n```" % (
                json.dumps(VIEWS + "/" + x["live"]), json.dumps(x.get("input", {}), ensure_ascii=False)))
        else:
            n.update(type="text", text=x["text"])
        if x.get("color"):
            n["color"] = x["color"]
        out.append(n)
        centers[x["id"]] = (ox + x["_w"] / 2, oy + x["_h"] / 2, n["id"])
        return
    if x.get("label"):
        g = {"id": gid("group", x.get("id", x["label"])), "type": "group", "label": x["label"],
             "x": int(ox), "y": int(oy), "width": int(x["_w"]), "height": int(x["_h"])}
        if x.get("color"):
            g["color"] = x["color"]
        out.append(g)
        if x.get("id"):
            centers[x["id"]] = (ox + x["_w"] / 2, oy + x["_h"] / 2, g["id"])
        ox, oy = ox + PAD, oy + PAD + LABEL_H
    lay = x.get("layout", "stack")
    if lay == "stack":
        for c in x.get("cards", []):
            place(c, ox, oy, out, centers)
            oy += c["_h"] + GAP
    elif lay == "row":
        for c in x.get("cards", []):
            place(c, ox, oy, out, centers)
            ox += c["_w"] + GAP
    elif lay == "grid":
        n = max(1, x.get("columns", 2))
        for i, c in enumerate(x.get("cards", [])):
            col, row = i % n, i // n
            place(c, ox + sum(x["_colw"][:col]) + GAP * col, oy + sum(x["_rowh"][:row]) + GAP * row, out, centers)
    elif lay == "tree":
        for c, (px, py) in zip(x.get("cards", []), x["_tree"]):
            place(c, ox + px, oy + py, out, centers)
    elif lay in ("graph", "force"):
        for c, (px, py) in zip(x.get("cards", []), x["_gpos"]):
            place(c, ox + px, oy + py, out, centers)
    elif lay == "hub":
        side, (mid_w, mid_h) = x["_side"], x["_mid"]
        iw = x["_iw"]
        th = side["top"][1]
        my = oy + (th + GAP * 2 if th else 0)
        mx = ox + (iw - mid_w) / 2
        # top and bottom rows, centred
        for s, sy in (("top", oy), ("bottom", my + mid_h + GAP * 2)):
            cx = ox + (iw - side[s][0]) / 2
            for c in x.get(s, []):
                place(c, cx, sy, out, centers)
                cx += c["_w"] + GAP
        # left column, centre, right column
        lw = side["left"][0]
        cy = my + (mid_h - side["left"][1]) / 2
        for c in x.get("left", []):
            place(c, mx + (lw - c["_w"]), cy, out, centers)
            cy += c["_h"] + GAP
        cxx = mx + (lw + GAP * 2 if lw else 0)
        place(x["center"], cxx, my + (mid_h - x["center"]["_h"]) / 2, out, centers)
        rx = cxx + x["center"]["_w"] + GAP * 2
        cy = my + (mid_h - side["right"][1]) / 2
        for c in x.get("right", []):
            place(c, rx, cy, out, centers)
            cy += c["_h"] + GAP


def sides(a, b):
    dx, dy = b[0] - a[0], b[1] - a[1]
    if abs(dx) >= abs(dy):
        return ("right", "left") if dx > 0 else ("left", "right")
    return ("bottom", "top") if dy > 0 else ("top", "bottom")


def load_canvas(path):
    if os.path.exists(path):
        try:
            with open(path, encoding="utf-8") as f:
                return json.load(f)
        except Exception:
            pass
    return {"nodes": [], "edges": []}


def render(spec, out_path):
    old = load_canvas(out_path)
    seed = []
    spec_node = next((n for n in old.get("nodes", []) if n.get("id") == "spec"), None)
    if spec_node is None and spec.get("spec"):
        spec_node = {"id": "spec", "type": "text", "x": 0, "y": 0, "width": 560,
                     "height": text_height(spec["spec"], 560), "color": "6", "text": spec["spec"]}
        seed = [spec_node]
    x0 = spec_node["x"] + spec_node["width"] + GAP * 4 if spec_node else 0
    y0 = spec_node["y"] if spec_node else 0
    nodes, centers = [], {}
    y = y0
    if spec.get("header"):
        hdr = {"id": "_header", "text": spec["header"], "width": spec.get("header_width", 1200), "color": "2"}
        measure(hdr)
        place(hdr, x0, y, nodes, centers)
        y += hdr["_h"] + GAP * 3
    for row in spec.get("rows", []):
        x, rh = x0, 0
        for b in row:
            w, h = measure(b)
            place(b, x, y, nodes, centers)
            x += w + GAP * 3
            rh = max(rh, h)
        y += rh + GAP * 3
    edges = []
    for e in spec.get("edges", []):
        if e["from"] not in centers or e["to"] not in centers:
            print("  skipped edge %s -> %s (unknown id)" % (e["from"], e["to"]), file=sys.stderr)
            continue
        a, b = centers[e["from"]], centers[e["to"]]
        fs, ts = sides(a, b)
        fs, ts = e.get("fromSide") or fs, e.get("toSide") or ts   # an edge may name its sides (e.g. a tree: top -> bottom)
        ed = {"id": gid("edge", e["from"], e["to"], e.get("label", "")), "fromNode": a[2], "fromSide": fs,
              "toNode": b[2], "toSide": ts, "toEnd": "arrow"}
        for k in ("label", "color"):
            if e.get(k):
                ed[k] = e[k]
        edges.append(ed)
    # keep hand-made nodes/edges
    keep_n = seed + [n for n in old.get("nodes", []) if not str(n.get("id", "")).startswith("g-")]
    keep_e = [e for e in old.get("edges", []) if not str(e.get("id", "")).startswith("g-")]
    ids = {n["id"] for n in nodes + keep_n}
    all_edges = [e for e in edges + keep_e if e["fromNode"] in ids and e["toNode"] in ids]
    os.makedirs(os.path.dirname(os.path.abspath(out_path)), exist_ok=True)
    with open(out_path, "w", encoding="utf-8") as f:
        json.dump({"nodes": nodes + keep_n, "edges": all_edges}, f, indent="\t", ensure_ascii=False)
    print("rendered %s: %d nodes, %d edges (%d hand-made nodes kept)" % (out_path, len(nodes), len(edges), len(keep_n)))


# ------------------------------------------------------------------ context helper
def rows_from_envelope(env):
    """The plugin's answer as {name: frontmatter}. A failed or empty answer is an error, never an empty graph."""
    if not env.get("success"):
        raise khora_common.KitError("the khora plugin failed: " + str(env.get("error") or "no reason given"))
    rows = (env.get("value") or {}).get("values") or []
    if not rows:
        raise khora_common.KitError("the graph is empty; Dataview may still be indexing. Wait and retry.")
    return {r[0]: r[1] for r in rows}


def graph_data():
    """Every entity's frontmatter, by name, through the khora plugin's Dataview queue."""
    base = os.path.join(khora_common.obsidian_tmp(), "khora", "dataview")
    inp, out = os.path.join(base, "in"), os.path.join(base, "out")
    os.makedirs(inp, exist_ok=True)
    os.makedirs(out, exist_ok=True)
    rid = str(uuid.uuid4())
    fin, fout = os.path.join(inp, rid + ".dql"), os.path.join(out, rid + ".json")
    with open(fin, "w", encoding="utf-8") as f:
        f.write('TABLE WITHOUT ID file.name AS name, file.frontmatter AS fm FROM "' + ENTITIES + '"')
    try:
        khora_common.obsidian("command", "id=khora:dataview-query")
        for _ in range(60):
            if os.path.exists(fout):
                time.sleep(0.2)
                with open(fout, encoding="utf-8") as f:
                    env = json.load(f)
                try:
                    graph = rows_from_envelope(env)
                except khora_common.KitError as e:
                    sys.exit("graph: " + str(e))
                return graph
            time.sleep(0.25)
        sys.exit("graph: no answer from the khora plugin (is Obsidian running?)")
    finally:
        for f in (fin, fout):
            if os.path.exists(f):
                os.remove(f)


def graph_dump():
    sys.stdout.reconfigure(encoding="utf-8")
    print(json.dumps(graph_data(), ensure_ascii=False, indent=1))


# ------------------------------------------------------------------ snapshots: agents look at what they render
def plugin_queue(cmd, payload, timeout=90):
    """Write a request into the khora plugin's queue dir, run its command, return the envelope."""
    base = os.path.join(khora_common.obsidian_tmp(), "khora", cmd)
    inp, out = os.path.join(base, "in"), os.path.join(base, "out")
    os.makedirs(inp, exist_ok=True)
    os.makedirs(out, exist_ok=True)
    rid = str(uuid.uuid4())
    fin, fout = os.path.join(inp, rid + ".json"), os.path.join(out, rid + ".json")
    with open(fin, "w", encoding="utf-8") as f:
        json.dump(payload, f)
    try:
        khora_common.obsidian("command", "id=khora:" + cmd)
        t0 = time.time()
        while time.time() - t0 < timeout:
            if os.path.exists(fout):
                time.sleep(0.2)
                with open(fout, encoding="utf-8") as f:
                    return json.load(f)
            time.sleep(0.3)
        sys.exit("%s: no answer from the khora plugin (is Obsidian running?)" % cmd)
    finally:
        for f in (fin, fout):
            if os.path.exists(f):
                os.remove(f)


def snapshot(canvas, shots_path=None):
    """PNG captures of a canvas, taken by the plugin in a pop-out window that closes again.
    shots (JSON list): {"name", optional "node": id | "bbox": [x0, y0, x1, y1], optional "scale"}; default: fit."""
    shots = [{"name": "fit"}]
    if shots_path:
        with open(shots_path, encoding="utf-8") as f:
            shots = json.load(f)
    rel = os.path.relpath(os.path.abspath(canvas), khora_common.repo_root()).replace(os.sep, "/")
    env = plugin_queue("canvas-snapshot", {"canvas": rel, "shots": shots, "width": 1600, "height": 1000},
                       timeout=30 + 6 * len(shots))
    if not env.get("success"):
        sys.exit("snapshot failed: %s" % env.get("error"))
    v = env["value"]
    sys.stdout.reconfigure(encoding="utf-8")
    for s in v["shots"]:
        print("%s  %s  scale=%s zoom=%s%s" % (s["name"], s["path"], s.get("scale"), s.get("zoom"),
                                              "  focus=%s" % json.dumps(s["focus"]) if s.get("focus") else ""))
    print("nodes=%s entity cards=%s" % (v.get("nodes"), v.get("entities")))
    for g in v.get("groups", []):
        print("  group %-38s depth=%s members=%s role=%s badge=%s" % (repr(g.get("label")), g.get("depth"), g.get("members"), g.get("role"), repr(g.get("badge"))))


# ------------------------------------------------------------------ the System Model canvas
# A layout built from the graph alone, without agent judgement: one native file card per waypoint
# (editable in place; the khora plugin dresses it with its kind's badge from [Presentation]) and one
# labelled edge per relationship between two cards on the canvas. Columns by kind, ordered so that
# each card sits near what points at it.
SYSTEM_MODEL = "dashboards/System Model.canvas"
SM_COLUMNS = [  # (row, label, kind, canvas colour of the group)
    (0, "Goals", "Goal v1.0.0", "2"),
    (0, "User Needs", "User Need v1.0.0", "5"),
    (0, "Features", "Feature v1.0.0", "4"),
    (0, "Systems", "System v1.0.0", "6"),      # C4: a System is made of Containers (surfaces, the engine),
    (0, "Containers", "Container v1.0.0", "6"),  # a Container of Components (not modelled for now)
    (0, "Components", "Component v1.0.0", "6"),
    (0, "Design decisions", "Decision v1.0.0", "3"),
    (1, "Checks", "Check v1.0.0", "1"),
    (1, "Risks", "Risk v1.0.0", "1"),
    (1, "Open questions", "Question v1.0.0", None),
]
SM_EDGES = ["motivates", "supported_by", "contains", "implemented_by", "decomposes_into", "uses",
            "validates", "threatens", "about", "corresponds_to"]
SM_SIZE = {"Question v1.0.0": (400, 200), "Decision v1.0.0": (400, 240)}


def link_names(v):
    return [re.sub(r"^\[\[|\]\]$", "", str(x)).split("|")[0].strip() for x in (v if isinstance(v, list) else [v] if v else [])]


def system_model_layout(graph, anchor="System Model", columns=False, prev=None):
    """Layout JSON for the System Model canvas, from the graph (name -> frontmatter)."""
    mine = {n: fm for n, fm in graph.items()
            if fm.get("identity__type") == "particular" and anchor in link_names(fm.get("relationships__in_context_of"))
            and fm.get("properties__status") != "deprecated"}
    kind_of = {n: next((k for _, _, k, _ in SM_COLUMNS if k in link_names(fm.get("relationships__is_a"))), None)
               for n, fm in mine.items()}
    mine = {n: fm for n, fm in mine.items() if kind_of[n]}   # tours and other kinds are not on this canvas
    # order: walk the columns left to right; a card goes where the first card pointing at it sits
    order = {}
    for _, _, kind, _ in SM_COLUMNS:
        names = sorted(n for n, k in kind_of.items() if k == kind)
        def rank(n):
            ins = [order[m] for m, fm in mine.items() if m in order for key in SM_EDGES
                   if n in link_names(fm.get("relationships__" + key))]
            outs = [order[t] for key in SM_EDGES for t in link_names(mine[n].get("relationships__" + key)) if t in order]
            near = ins or outs
            return (sum(near) / len(near) if near else 1e9, n.lower())
        for i, n in enumerate(sorted(names, key=rank)):
            order[n] = i
    edges = [{"from": n, "to": t, "label": key}
             for n, fm in mine.items() for key in SM_EDGES
             for t in link_names(fm.get("relationships__" + key)) if t in mine]
    for e in edges:
        if SM_EDGE_COLOR.get(e["label"]):
            e["color"] = SM_EDGE_COLOR[e["label"]]
    if not columns:
        # force layout with a left-to-right flow along why -> how links; unlinked cards in a grid below
        linked = {e["from"] for e in edges} | {e["to"] for e in edges}
        kinds = [k for _, _, k, _ in SM_COLUMNS]
        names = sorted(mine, key=lambda n: (kinds.index(kind_of[n]), order.get(n, 0)))
        card = lambda n: {"id": n, "file": "%s/%s.md" % (ENTITIES, n),
                          "width": SM_SIZE.get(kind_of[n], (400, 260))[0], "height": SM_SIZE.get(kind_of[n], (400, 260))[1]}
        flow = {"id": "model", "layout": "force", "cards": [card(n) for n in names if n in linked],
                "edge_len": 760, "margin": 160, "flow_gap": 1.1, "repel": 0.45, "gravity": 0.04, "gravity_y": 0.12,
                "prev": {n: c for n, c in (prev or {}).items() if n in linked},
                "links": [{"from": e["from"], "to": e["to"], "flow": e["label"] in SM_FLOW} for e in edges]}
        rows = [[flow]]
        loose = [n for n in names if n not in linked]
        if loose:
            rows.append([{"id": "unlinked", "label": "Not linked yet (%d)" % len(loose), "layout": "grid",
                          "columns": 6, "cards": [card(n) for n in loose]}])
        return {"spec": SM_SPEC, "header": _sm_header(), "rows": rows, "edges": edges}
    rows = [[], []]
    for row, label, kind, color in SM_COLUMNS:
        names = sorted((n for n, k in kind_of.items() if k == kind), key=lambda n: order[n])
        if not names:
            continue
        w, h = SM_SIZE.get(kind, (400, 260))
        block = {"id": "col-" + kind, "label": "%s (%d)" % (label, len(names)), "layout": "stack",
                 "cards": [{"id": n, "file": "%s/%s.md" % (ENTITIES, n), "width": w, "height": h} for n in names]}
        if color:
            block["color"] = color
        rows[row].append(block)
    return {"spec": SM_SPEC, "header": _sm_header(), "rows": [r for r in rows if r], "edges": edges}


# Links that carry the flow, left to right: why (Goals) -> for whom (User Needs) -> what (Features) -> how (Systems, Containers).
# `about`, `threatens` and `validates` carry none: a Decision, Risk or Check settles beside what it points at.
SM_FLOW = {"motivates", "supported_by", "contains", "implemented_by", "decomposes_into"}
# Edge colour by relationship (canvas colours: 1 red, 2 orange, 3 yellow, 4 green, 5 cyan, 6 purple).
SM_EDGE_COLOR = {"motivates": "2", "supported_by": "5", "contains": "4", "implemented_by": "6",
                 "decomposes_into": "6", "uses": "6", "validates": "4", "threatens": "1", "about": "3"}


def canvas_centres(path):
    """Entity name -> centre [x, y] of its file card on an existing canvas (where a person may have moved it)."""
    out = {}
    for n in load_canvas(path).get("nodes", []):
        if n.get("type") == "file" and str(n.get("file", "")).startswith(ENTITIES + "/"):
            name = n["file"][len(ENTITIES) + 1:-3]
            out[name] = [n["x"] + n["width"] / 2, n["y"] + n["height"] / 2]
    return out


def _sm_header():
    return ("## System Model\n"
            "Every active waypoint, decision and open question in [[System Model]], one editable note per card. "
            "Edges are the relationships, named by their key. Edit a card in place, or open its note; "
            "a new or removed note shows after `bash .claude/scripts/khora-canvas system-model`.\n\n"
            "Rendered %s by khora-canvas system-model" % datetime.date.today().isoformat())


SM_SPEC = ("## Spec\n"
           "**Purpose:** see and work on khora's system model in one place.\n\n"
           "**Shows:** every active particular in [[System Model]]: waypoints, design decisions, open questions. "
           "One native file card per note, so each note is edited in place. Relationships as edges labelled by key.\n\n"
           "**Layout:** a force layout flowing left to right, why to how: Goals, User Needs, Features, Components. "
           "Decisions, Risks and Checks settle beside what they point at. Edge colour = relationship. "
           "Each render starts from where the cards are, so moving a card by hand mostly sticks. "
           "Cards not linked yet sit in a grid below. Built by `khora-canvas system-model`, without agent judgement.\n\n"
           "**Not yet:** intended/observed gaps, tours.\n\n"
           "Owned by the team; the renderer never changes this card.")


def main():
    if len(sys.argv) >= 4 and sys.argv[1] == "render":
        with open(sys.argv[2], encoding="utf-8") as f:
            render(json.load(f), sys.argv[3])
    elif len(sys.argv) >= 3 and sys.argv[1] == "spec":
        n = next((n for n in load_canvas(sys.argv[2]).get("nodes", []) if n.get("id") == "spec"), None)
        sys.stdout.reconfigure(encoding="utf-8")
        print(n["text"] if n else "No Spec card (node id 'spec') on this canvas.")
    elif len(sys.argv) >= 2 and sys.argv[1] == "graph":
        graph_dump()
    elif len(sys.argv) >= 3 and sys.argv[1] == "snapshot":
        snapshot(sys.argv[2], sys.argv[3] if len(sys.argv) >= 4 else None)
    elif len(sys.argv) >= 2 and sys.argv[1] == "system-model":
        rest = [a for a in sys.argv[2:] if a != "--columns"]
        out = rest[0] if rest else SYSTEM_MODEL
        fresh = "--fresh" in sys.argv   # ignore the current positions and lay out from scratch
        rest = [a for a in rest if a != "--fresh"]
        out = rest[0] if rest else SYSTEM_MODEL
        render(system_model_layout(graph_data(), columns="--columns" in sys.argv,
                                   prev=None if fresh else canvas_centres(out)), out)
    else:
        print(__doc__)
        sys.exit(2)


if __name__ == "__main__":
    main()
