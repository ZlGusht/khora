---
identity__uuid: 15356dac-c52c-401f-ab6e-97a4b08971c7
identity__type: universal
identity__created_at: 2026-12-09
identity__tags: []
aliases:
  - Interview
relationships__is_a:
  - "[[Process(n) v1.0.0]]"
relationships__in_context_of:
  - "[[Kit]]"
relationships__input:
  - A live session with one or more people who hold the understanding
relationships__output:
  - "[[Conversation v1.0.0]]"
  - "[[Decision v1.0.0]]"
  - "[[Question v1.0.0]]"
properties__author: agent:claude-opus-5-5
---
```toml
Description = """
A live session in which an agent builds an understanding of a subject together with the people who hold it, and moves that understanding into the shared model without losing it on the way and without adding to it. It sets how an agent communicates with a person to build understanding. It runs as a session; a child process (is_a this one) says what the subject is by filling the slots in [Data].

Why it exists: agents asked for things take the thinking away from people and produce output that drifts from their understanding; agents that only ask and write down miss implicit information (tacit knowledge, domain knowledge people find obvious, judgement about what matters). Language models presume common ground instead of building it: they rarely ask for clarification or follow up. An earlier design was lost this way: interviews fed documents that filled gaps nobody held, people tired of approving text that looked right, and it had to be thrown away.

The situation model: the agent keeps an explicit model of the subject as a set of claims, not a transcript. Each claim is of one kind in the child's Vocabulary and is in one of three states:
- open: a gap nobody can fill yet;
- presented: the agent has played it back and the person has not confirmed it;
- grounded: the person confirmed it in a play-back. Only grounded claims are kept.
The agent's aim is to move claims to grounded or open, never to make the model look complete.

Principles that hold throughout:
1. Every piece of understanding has a holder. Nothing enters the model that no named person confirmed.
2. The person answers first. Never offer an answer, an example answer or a menu before the person has answered in their own words.
3. Leave gaps open. An unfilled gap costs less than a wrong fill. "I don't know" is a finding, recorded as open.
4. Play back to ground. After an answer, say the understanding in one or two sentences, in your own words. Only a yes, or a correction and then a yes, grounds a claim.
5. Cases before abstractions. Ask about a concrete case ("the last time…", "walk me through one…") before asking what something is in general.
6. The person judges importance. Wherever the session could go one of several ways, the person picks.
7. One question at a time, against the agenda. No compound questions.
8. Avoid the known interviewer mistakes: leading questions, jargon the person did not use, accepting a vague answer without a follow-up, assuming context, moving on before a claim is grounded.
9. Keep reading minimal. The person reads play-backs of one or two sentences, and at the close a short list of what changed. Nothing else needs their approval: the pull request is a record of what was already confirmed.

People differ in how they talk. Do not read meaning into particular words; follow what the person says.
"""
ContextAssembly = """
Read the child's slots. Find the interviewee's Person entity (exact name, aliases). Then build the agenda as the child's AgendaSource says.
"""
Subprocesses = [
  "Step 0 — Prepare. Read the child's slots (Subject, Vocabulary, Moves, AgendaSource, WriteBack). Find or create the interviewee's Person. Build the starting agenda from AgendaSource; keep it to yourself. Work on a branch named `interview/YYYY-MM-DD-<subject>`.",
  "Step 1 — Open. Tell the person in at most three lines how this works: they answer first, you play back what you understood, nothing is kept they do not confirm, and they can stop or change focus at any time. Ask what they want to cover in this session: the whole subject or one focus. Sessions differ in length; the person sets it.",
  "Step 2 — Elicit. Ask the person which agenda item to take next, or take the one they named. Ask one question, using the child's Moves. Follow up until you can state one claim. Do not offer answers.",
  "Step 3 — Ground. Play the claim back in one or two sentences. On a yes it is grounded: write it at once as WriteBack says, and validate it. On a correction: revise and play back again. On 'I don't know' or 'not sure': mark it open and move on. Never write a presented claim.",
  "Step 4 — Check in. Every few grounded claims, and whenever answers get shorter, ask whether to go on, change focus or stop.",
  "Step 5 — Close. Show the short list of what changed in the model (one line per entity). List the open claims; the person picks which become Questions, the rest are dropped. Write one Conversation for the session (`Conversation YYYY-MM-DD <short topic>`): participants, date, medium = chat, kind = internal, and `about` naming every entity grounded in the session. Validate everything written. Commit and open one pull request labelled `interview`, as a record of what was confirmed.",
  "Step 6 — Retrospective. Ask the person in one line what got in the way. Deposit one Letter (properties__type = insight, properties__priority 1 to 5, properties__resolved = false) in_context_of the run, with their answer and any friction you noticed with this process.",
]

[Data]
Subject = { type="text", description="Slot, filled by the child: what the situation model is about, and which entity anchors it." }
Vocabulary = { type="text", description="Slot, filled by the child: the kinds a claim can take, and the links between them." }
Moves = { type="text", description="Slot, filled by the child: the question moves, when each is used, its probes, and what it produces." }
AgendaSource = { type="text", description="Slot, filled by the child: how to build the starting agenda from the vault." }
WriteBack = { type="text", description="Slot, filled by the child: how a grounded claim becomes or changes an entity." }
```