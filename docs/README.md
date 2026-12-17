# Documentation

Start with the overview documents, then use the folders for per-endpoint and library detail.

| Document | Contents |
| --- | --- |
| [architecture.md](architecture.md) | Services, ports, Eureka, HTTP calls, Kafka event flow, Gemini integration, request flows |
| [data-model.md](data-model.md) | PostgreSQL and MongoDB schemas, the Kafka message, and how services reference each other |
| [api.md](api.md) | All endpoints with request, response and error codes |
| [business-logic.md](business-logic.md) | Step-by-step logic per service, including the Kafka consumer and recommendation generation |
| [tradeoffs.md](tradeoffs.md) | Design decisions, their costs, and suggested next steps |

| Folder | Contents |
| --- | --- |
| [api-quick-reference](api-quick-reference/) | Per-endpoint reference for userService: method, path, request, response, status codes |
| [api-summary](api-summary/) | How userService handles an incoming request, layer by layer |
| [utils](utils/) | Libraries, frameworks and techniques used in the code, and how they work |

Documentation reflects the code currently in the repository. Items not yet implemented are marked as such. The `api-quick-reference` and `api-summary` folders cover userService; `utils` explains the libraries in use, including Kafka; [api.md](api.md) and the overview documents cover all services.
