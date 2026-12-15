# Architecture

## Context

Who and what the system talks to.

```mermaid
flowchart LR
    user([Caller]) -->|HTTPS| svc[Service]
    svc --> db[(Database)]
    svc -.->|events| ext[Downstream consumer]
```

## Main flow

The one request path that matters most, step by step.

```mermaid
sequenceDiagram
    participant C as Caller
    participant S as Service
    participant D as Database
    C->>S: Request
    S->>D: Read or write in one transaction
    D-->>S: Result
    S-->>C: Response
```

## Data model

The core tables or entities and the one invariant each must keep.

## Where state lives

What is stored, where, and what is safe to lose.
