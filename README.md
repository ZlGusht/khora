# khora

khora is a unification layer for prototyping, developing, scaling and integrating systems. Everything is data, the system grows out instead of being built, scale compounds value instead of adding cost, and meaning is stored and manipulated at its core.

## What khora is for

Each thing exists once, and every tool, view and agent reads that one entity.

![Today each tool keeps its own copy; with khora each thing exists once](docs/visuals/one-model-instead-of-copies.png)

The four uses from the product requirements, as steps you take and steps khora takes.

![Four ways to use khora](docs/visuals/four-ways-to-use-khora.png)

Six sample systems were specified in the earlier design ([`docs/archive/systems/`](docs/archive/systems/)). None is built yet.

![Six sample systems on one khora](docs/visuals/sample-systems.png)

One of them, the furniture workshop, from sync to write-back.

![A quote from past work, in six steps](docs/visuals/quote-from-past-work.png)

## Working in this repository

- Open the repository folder in Obsidian as a vault, and turn community plugins on. On a Linux machine without a screen, Obsidian runs headless instead; `claude` sets it up.
- Run `claude` in the folder. It walks you through the rest of the setup.
- Read [`docs/archive/khora-kit.md`](docs/archive/khora-kit.md): how calls become decisions, and decisions become documents.

## Documents

- [`docs/PRD.md`](docs/PRD.md): product requirements (draft).
- [`docs/visuals/`](docs/visuals/): the images above.

The earlier design, its Decisions and its code are archived: documents in [`docs/archive/`](docs/archive/), vault particulars in `blob/archive/`, and the code at the git tag `pre-cleanup`.
