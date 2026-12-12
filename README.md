# khora

khora is a unification layer for prototyping, developing, scaling and integrating systems. Everything is data, the system grows out instead of being built, scale compounds value instead of adding cost, and meaning is stored and manipulated at its core.

## What khora is for

Each thing exists once, and every tool, view and agent reads that one entity.

![Today each tool keeps its own copy; with khora each thing exists once](docs/visuals/one-model-instead-of-copies.png)

The four uses from the product requirements, as steps you take and steps khora takes.

![Four ways to use khora](docs/visuals/four-ways-to-use-khora.png)

Six sample systems were specified in the earlier design (at the tag `pre-cleanup`, `docs/systems/`). None is built yet.

![Six sample systems on one khora](docs/visuals/sample-systems.png)

One of them, the furniture workshop, from sync to write-back.

![A quote from past work, in six steps](docs/visuals/quote-from-past-work.png)

## Working in this repository

This repository holds khora's code and product documents. The khora kit, the Obsidian vault the team designs and plans in, is not in it:

- The kit is a folder synced between team members with Syncthing.
- This repository must be cloned into the kit folder as `repo/`: from the kit folder, `git clone https://github.com/ZlGusht/khora repo`. The kit's scripts look for it there, and Syncthing skips `repo/`.
- Open the kit folder in Obsidian as a vault, and run `claude` there. It walks you through the rest of the setup.
- The kit's history up to its extraction is in this repository's git history.

## Documents

- [`docs/PRD.md`](docs/PRD.md): product requirements (draft).
- [`docs/visuals/`](docs/visuals/): the images above.
- [`src/README.md`](src/README.md): how the code is built.

The earlier design, its Decisions, loop runs and code are kept at the git tag [`pre-cleanup`](https://github.com/ZlGusht/khora/tree/pre-cleanup), not in this tree:

- Browse them as a folder outside the kit: `git worktree add <folder> pre-cleanup`.
- Read one file: `git show "pre-cleanup:<path>"`.
