# Documentation

Start with the overview documents, then use the folders for per-endpoint and library detail.

| Document | Contents |
| --- | --- |
| [architecture.md](architecture.md) | Services, ports, Eureka, inter-service calls, timeouts, request flows |
| [data-model.md](data-model.md) | PostgreSQL and MongoDB schemas and how services reference each other |
| [api.md](api.md) | All endpoints with request, response and error codes |
| [business-logic.md](business-logic.md) | Step-by-step logic per service |
| [tradeoffs.md](tradeoffs.md) | Design decisions, their costs, and suggested next steps |

| Folder | Contents |
| --- | --- |
| [api-quick-reference](api-quick-reference/) | Per-endpoint reference for userService: method, path, request, response, status codes |
| [api-summary](api-summary/) | How userService handles an incoming request, layer by layer |
| [utils](utils/) | Libraries, frameworks and techniques used in the code, and how they work |

Documentation reflects the code currently in the repository. Items not yet implemented are marked as such. The `api-quick-reference`, `api-summary` and `utils` folders were written when only userService existed and cover that service; [api.md](api.md) and the overview documents cover all services.
