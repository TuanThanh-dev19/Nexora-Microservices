# Mermaid Architecture Diagram

Solid arrows are synchronous HTTP; dotted arrows are Kafka delivery. The diagram shows the four-service target after Catalog extraction. For the strict-consistency fallback, place Campus Catalog tables and handlers inside Ticket Operations and remove the Ticket↔Catalog HTTP calls.

```mermaid
flowchart LR
    SPA[React / Vite SPA] -->|Bearer, /api/v1| GW[Spring Cloud Gateway MVC]
    GW -->|/auth, /admin/users| ID[Identity Service]
    GW -->|/tickets, /technicians, /categories, /skills, /dashboard, /reports| T[Ticket Operations Service]
    GW -->|/locations, /assets, /equipment-types| C[Campus Catalog Service]
    GW -->|/notifications| N[Notification Service]

    T -->|current user, batch summaries| ID
    C -->|current user| ID
    N -->|current user| ID
    ID -->|ensure technician profile| T
    T -->|validate location/asset, ancestors| C
    C -->|reference-use check| T

    ID --> IDS[(Identity SQL Server DB)]
    T --> TS[(Ticket SQL Server DB)]
    T --> TM[(Ticket Mongo DB: comments)]
    T --> FS[(Persistent private uploads)]
    C --> CS[(Catalog SQL Server DB)]
    N --> NM[(Notification Mongo DB: notifications, audit archive)]

    TS --> OB[(Ticket outbox table)]
    OB -.->|publisher| K[(Kafka: ticket events v1)]
    K -.->|assigned / resolved| N
```

```mermaid
sequenceDiagram
    actor Manager
    participant G as Gateway
    participant T as Ticket Operations
    participant I as Identity
    participant C as Campus Catalog
    participant SQL as Ticket SQL
    participant O as Outbox publisher
    participant K as Kafka
    participant N as Notification
    Manager->>G: POST /api/v1/tickets/{id}/assign {version, technicianId}
    G->>T: forward Bearer and request
    T->>I: current ACTIVE roles + candidate status
    I-->>T: authoritative identity snapshot
    T->>SQL: lock ticket, then profile
    T->>C: location ancestor IDs
    C-->>T: ancestor IDs
    T->>SQL: check skill, area, capacity, version
    T->>SQL: commit status + assignment + history + outbox
    T-->>Manager: 200 status/version/currentAssignment
    O->>SQL: claim committed outbox row
    O-->>K: publish TicketAssigned
    K-->>N: consume event
    N->>N: insert notification by unique eventKey
```

The second diagram is a logical flow. The outbox publisher reads committed SQL rows; SQL Server itself does not publish directly to Kafka.
