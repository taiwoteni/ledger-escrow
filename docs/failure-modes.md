# Failure modes and limits

What breaks, under which conditions, and how you would know. Be specific: a limit stated with a number is more useful than a vague warning.

| Failure | Trigger | Effect | How it shows up | Mitigation |
| --- | --- | --- | --- | --- |
| Example: database unavailable | Container stopped or network partition | Writes fail; reads fail | Health check turns red; 503s | Retries with backoff; nothing written partially |

## Known limits

- Example: tested up to N requests per second on one machine; not tested beyond that.

## Not handled

Things this project deliberately does not protect against, and why.
