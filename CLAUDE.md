# Bank Management — Ledger & Payments Engine

Personal learning project (Java 17, Spring Boot 4, MySQL 8, RabbitMQ). The goal is learning, so explain the "why" of important choices in plain, simple English.

## Key documents
- `docs/DESIGN.md` — the design. It is the source of truth.
- `docs/TASKS.md` — the step-by-step task list. Work is requested as "do task X.Y".

## Working rules
- Do **one task at a time**, the one the user names. Read its "Refs" sections in DESIGN.md before coding. Don't start the next task.
- A task is done only when its "Done when" line is true and `mvn verify` passes. Then mark it `[x]` in TASKS.md.
- If the code shows DESIGN.md is wrong, say so and update DESIGN.md first.
- Write tests with every task. Never change a balance outside `PostingService`.
- Never commit secrets (keys, passwords); they come from environment variables (`.env.example` lists them).
- Spring Boot 4: check current docs when a name or package differs from Boot 3 tutorials (Jackson 3, modular starters).
