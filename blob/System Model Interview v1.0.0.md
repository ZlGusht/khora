---
identity__uuid: fae1e4a8-727c-43f9-9231-b54f64b8edfe
identity__type: universal
identity__created_at: 2026-12-09
identity__tags: []
aliases:
  - System Model Interview
relationships__is_a:
  - "[[Interview v1.0.0]]"
relationships__in_context_of:
  - "[[System Model]]"
relationships__input:
  - A live session with a person who holds an understanding of a system
relationships__output:
  - "[[Waypoint v1.0.0]]"
  - "[[Conversation v1.0.0]]"
  - "[[Decision v1.0.0]]"
  - "[[Question v1.0.0]]"
properties__author: agent:claude-opus-5-5
---
```toml
Description = """
An [[Interview v1.0.0]] that maps a person's understanding of one system onto the waypoint model: what they want the system to achieve, what it needs to do, how its parts work, and what could break it. It works for a new system with no model yet, for an existing model that needs its misconceptions and gaps found, and for extending a model with new needs, features and parts. Follow Interview's steps and principles; this process fills its slots.

Run it with `[[Execute Process v1.0.0]]` against this process. The run is is_a both [[Process Instance v1.0.0]] and this process, in_context_of the System it interviews about.
"""
ContextAssembly = """
For an existing System: query every particular in_context_of it (Waypoints, Decisions, Questions, Tours) with their relationships and authors. Query its Questions with no Decision that `answers` them. Read [[Waypoint v1.0.0]] and each waypoint kind for the relationship keys.
"""

[Data]
Subject = """
One [[System v1.0.0]], new or existing. If it does not exist yet, it is the first claim grounded in Frame.
"""
Vocabulary = """
Waypoint kinds and their links: [[Goal v1.0.0]] (motivates → User Need), [[User Need v1.0.0]], [[Feature v1.0.0]] (contains → Feature, implemented_by → Container), [[System v1.0.0]] (decomposes_into → Container, uses → System or Feature), [[Container v1.0.0]], [[Component v1.0.0]] (decomposes_into → Component), [[Check v1.0.0]], [[Risk v1.0.0]]. Read each kind for its exact keys before writing.
Also: [[Decision v1.0.0]] for an answer the person gives to an open Question; [[Question v1.0.0]] for a gap the person wants kept. Tours are not written here; their bridges are for people to write.
"""
Moves = """
Four moves. The person chooses where to go next within them.

Frame — always first. Probes: What is it for? Who uses it, and what are they trying to get done? What is outside it, and what does it work with? What would make it a failure even if it works? What would you add next, and for whom? Produces: the System, Goals, User Needs, external Systems. For an existing system, Frame starts as a play-back: say in two sentences what the model says the system is for and who it serves, and let the person correct it.

Walk through — for any area the model does not reach yet. Probes: Take one real case end to end, the last time it happened or would happen. What does it touch at each step? How would you know that step worked? Where does it go wrong? Produces: Features, Containers, Components, Checks, Risks.

Ladder — from every waypoint grounded in the session. Probes: So what? What does this make possible (up: Container → Feature → User Need → Goal)? How? What makes this happen (down: Goal → User Need → Feature → Container → Component)? What breaks it (sideways: Risk)? How would you know it works (sideways: Check)? Produces: links, and the missing rungs between waypoints.

Gap pass — for an existing model. Walk the agenda's gaps one at a time and ask about each in the person's terms. Produces: answers, corrections, Questions.
"""
AgendaSource = """
New system: Frame, then Walk through for each User Need the person picks.
Existing system, in this order: (1) Frame as a play-back; (2) open Questions in_context_of the System with no answering Decision; (3) waypoints with no relationship to another waypoint; (4) kinds with no instances in the System; (5) waypoints whose properties__author starts with `agent:`, which no person holds yet. Show the person the size of each group in one line and let them pick.
"""
WriteBack = """
- A new grounded waypoint: is_a its kind, model = intended, status = active, in_context_of the System and [[System Model]], properties__author = the interviewee's name. Name it in a few words (about 18 characters); the full statement goes in its Description, in the person's terms. Add the links grounded with it.
- An existing waypoint the person confirms: if its author starts with `agent:`, set properties__author to the person. Nothing else changes.
- An existing waypoint the person corrects: if its author starts with `agent:`, rewrite it as corrected and set properties__author to the person. If a person holds it, do not change it: write a Question naming both views, in_context_of the System.
- An existing waypoint the person says no longer belongs: if its author starts with `agent:`, set status = deprecated. If a person holds it, write a Question.
- An answer to an open Question: a Decision with decided_by = the person, quote = their words (only the decision's own words; nothing personal), originates_in = the session's Conversation, answers = the Question, in_context_of the System. If it contradicts an active Decision, write a Question instead; superseding is for the team.
"""
```