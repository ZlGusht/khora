---
identity__uuid: a81544b2-e014-4acf-9774-4c9c685674db
identity__type: particular
identity__created_at: 2026-12-07
identity__tags: []
relationships__is_a:
  - "[[System v1.0.0]]"
relationships__in_context_of:
  - "[[System Model]]"
relationships__decomposes_into:
  - "[[Activity tracker]]"
  - "[[Meal processor]]"
  - "[[Meal accessor]]"
  - "[[Store tracker]]"
relationships__uses:
  - "[[Store data]]"
  - "[[Activity sources]]"
  - "[[Sync external data]]"
  - "[[Layered domain models]]"
properties__model: "intended"
properties__status: "active"
properties__external: false
properties__author: agent:claude-opus-5-5
---
## Description

Helps a person keep an interesting and nutritious diet that fuels their activity. It covers meal tracking and planning, activity tracking, a recipe index and a shopping list. Its data: Store, Product, Activity, Recipe, Meal.

## Responsibility

Works only on the present: up-to-date information, and the plans generated from it. Physical activity is tracked outside the system.

## Interface

Takes in personal activity data, personal preferences and recipe stores. Gives out grocery and nutrition plans.