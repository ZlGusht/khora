---
identity__uuid: 10bb21cc-634d-4092-934f-f0f80d66edd6
identity__type: particular
identity__created_at: 2026-12-07
identity__tags: []
relationships__is_a:
  - "[[Container v1.0.0]]"
relationships__in_context_of:
  - "[[Nutrition]]"
  - "[[System Model]]"
relationships__uses:
  - "[[Meal accessor]]"
  - "[[Store tracker]]"
properties__model: "intended"
properties__status: "active"
properties__author: agent:claude-opus-5-5
---
## Description

Drafts potential plans that meet the demand.

## Interface

Gets the demand from the activity tracker. Uses the meal accessor to draft potential plans. On the user's confirmation, creates the optimized grocery plan with the store tracker.