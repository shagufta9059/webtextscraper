# WebTextScraper

**Extract readable text from webpages without the surrounding clutter.**

WebTextScraper is an independent full-stack web application built with Java, Spring Boot and React. It transforms publicly accessible webpages into clean, readable plain text, making articles, documentation and other text-heavy pages easier to read and copy.

[Open the live application](https://webtextscraper-frontend.onrender.com/) · [GitHub repository](https://github.com/shagufta9059/webtextscraper)

## Problem Statement

While reading online articles or technical documentation, users often encounter distracting advertisements, navigation menus, pop-ups and unrelated content. Copying the useful information manually can be time-consuming.

WebTextScraper provides a simple alternative: paste a webpage URL and extract its readable content through a single interface.

## Features

- Extract titles and readable text from publicly accessible HTTP and HTTPS webpages.
- Prioritize article and main-content sections while removing common page clutter.
- Preserve headings, paragraph breaks, lists and code blocks as plain text.
- Follow valid redirects, validating each destination before fetching it.
- Copy extracted text to the clipboard.
- Display distinct loading states for server startup and webpage extraction.
- Cancel a pending request from the frontend.
- Offer a user-initiated slower retry after an upstream timeout; never retry blocked or rate-limited responses automatically.
- Extract text from a saved HTML file when direct URL extraction is unavailable, provided the user is authorized to process that content.
- Report meaningful errors for blocked websites, rate limits, invalid URLs, timeouts, unsupported content and empty pages.

## Tech Stack

| Layer | Technologies | Purpose |
| --- | --- | --- |
| Programming language | Java 25 | Backend application logic |
| Backend | Spring Boot 4.1.3, Spring Web MVC | REST API and request processing |
| Frontend | React 19, JavaScript, HTML5, CSS3 | Responsive user interface |
| Frontend tooling | Vite, npm, ESLint | Development, bundling and linting |
| HTTP client | OkHttp 4.12.0 | Fetching remote webpages |
| HTML parsing | Jsoup 1.23.2 | DOM parsing and text extraction |
| Utility library | Lombok | Model boilerplate reduction |
| Testing | JUnit Jupiter, Node.js Test Runner | Backend fixtures and frontend API tests |
| Build | Maven, Maven Wrapper | Dependency management and Java build |
| Security | URL validation, DNS checks, CORS, request limits | Reduce server-side request forgery (SSRF) and resource-abuse risks |
| Containerization | Docker | Reproducible backend packaging |
| Deployment | Render | Frontend and backend hosting |
| Version control | Git, GitHub | Source-code management |
| IDE | IntelliJ IDEA | Java development |

The application does not require a database, an AI API, or a paid scraping service.

## System Architecture

```mermaid
flowchart LR
    U["User / Browser"] --> F["React + Vite frontend"]
    F -->|"Health check / REST request"| C["Spring MVC controller"]
    C --> S["WebScrapeService"]
    S -->|"URL mode"| V["PublicUrlPolicy"]
    V --> H["OkHttp HTTP client"]
    H --> W["Public website"]
    W -->|"HTML / plain text"| H
    H --> J["Jsoup parser"]
    S -->|"Saved HTML file"| J
    J --> E["HtmlTextExtractor"]
    E -->|"ScrapeResult JSON"| C
    C --> F
    F -->|"Readable text / Copy"| U
```

### Request Workflow

```mermaid
flowchart TD
    A["Enter a URL or select an HTML file"] --> B["Check backend readiness"]
    B --> C{"Input type?"}
    C -->|"URL"| D["Validate website URL and DNS destination"]
    D --> E["Fetch public webpage within limits"]
    E --> G{"Content accessible?"}
    G -->|"Yes"| H["Parse HTML with Jsoup"]
    G -->|"No"| I["Display meaningful error"]
    C -->|"Saved HTML"| H
    H --> J["Remove common clutter and identify main content"]
    J --> K["Format readable text"]
    K --> L["Return JSON response"]
    L --> M["Display and copy extracted text"]
    I --> N["Offer saved HTML option where appropriate"]
```

## REST API

| Method | Endpoint | Description |
| --- | --- | --- |
| GET | `/api/health` | Check whether the backend is ready; returns `OK` |
| POST | `/api/scrape` | Extract text from a public webpage URL (optional query parameter `slow=true` for the longer fetch budget) |
| POST | `/api/extract-html` | Extract text from an uploaded HTML file using multipart form data |

Example request to `POST /api/scrape`:

```json
{
  "url": "https://example.com/"
}
```

Illustrative successful response:

```json
{
  "url": "https://example.com/",
  "title": "Example Domain",
  "text": "Extracted webpage text appears here.",
  "truncated": false
}
```

Errors include a machine-readable `code` and a user-friendly `error` message.

## Engineering Challenges and Solutions

| Challenge | Solution |
| --- | --- |
| Free-hosting cold starts | A readiness request begins when the frontend opens; extraction starts after the backend reports readiness. |
| Relative and absolute HTTP redirects | Manually follow up to five redirects with destination validation and loop detection. |
| Slow or unresponsive websites | Connection/read timeouts, separate frontend extraction timeout, and an explicit slower retry after upstream timeout. |
| Noisy HTML | Remove common non-content elements and prioritize semantic article/main sections. |
| Website access restrictions | Distinguish blocked, method-rejected (HTTP 405), rate-limited and unavailable content; provide an authorized saved-HTML alternative. |
| Invalid or unsafe URLs | Restrict schemes, hosts and ports; check resolved IP addresses and validate redirect destinations. |
| Resource consumption | Reject oversized responses/uploads and limit concurrent extractions with a semaphore. |

### Security and Reliability

- Accept HTTP and HTTPS public domain URLs on standard ports.
- Reject direct IP literals, local/internal hostnames, user credentials in URLs and restricted resolved addresses.
- Validate redirect destinations and disallow HTTPS-to-HTTP downgrades.
- Use a custom OkHttp DNS policy and disable automatic redirects and proxy routing.
- Parse HTML without executing webpage scripts or loading embedded resources.
- Limit concurrent extraction requests to two, fetched or uploaded content to 4 MB, and extracted text to 100,000 characters.
- Target a 12-second network fetch budget (20 seconds when using the explicit slower retry) across redirect hops; DNS resolution and parsing can add time.
- Allow up to 100 seconds for frontend readiness, 25 seconds for a normal extraction response and 35 seconds for a slower retry.
- Restrict cross-origin requests to configured frontend origins and avoid exposing server stack traces.

These measures reduce common risks; they are not a substitute for a production security audit, infrastructure egress controls or abuse monitoring.

## Project Structure

```text
webtextscraper/
├── frontend/
│   ├── src/
│   │   ├── App.jsx
│   │   ├── App.css
│   │   └── extractionApi.js
│   ├── tests/
│   │   └── extractionApi.test.js
│   ├── package.json
│   └── vite.config.js
├── src/
│   ├── main/
│   │   ├── java/com/webtextscraper/
│   │   │   ├── controller/
│   │   │   │   └── WebScrapeController.java
│   │   │   ├── model/
│   │   │   │   ├── ScrapeRequest.java
│   │   │   │   └── ScrapeResult.java
│   │   │   ├── service/
│   │   │   │   ├── WebScrapeService.java
│   │   │   │   ├── HtmlTextExtractor.java
│   │   │   │   ├── PublicUrlPolicy.java
│   │   │   │   └── ScrapeException.java
│   │   │   └── WebtextscraperApplication.java
│   │   └── resources/
│   │       └── application.properties
│   └── test/
├── Dockerfile
├── pom.xml
├── mvnw
├── mvnw.cmd
└── README.md
```

## Run Locally

### Prerequisites

- JDK 25
- Node.js compatible with the configured Vite version (Node.js 24 recommended)
- npm and Git

Open the project in IntelliJ IDEA.

### 1. Start the backend

From the project root in Windows PowerShell:

```powershell
.\mvnw.cmd clean test
.\mvnw.cmd spring-boot:run
```

Backend: [http://localhost:8081](http://localhost:8081)

### 2. Start the frontend

In a second terminal:

```powershell
cd frontend
npm ci
npm run dev
```

Frontend: [http://localhost:5173](http://localhost:5173)

The Vite development proxy routes `/api` requests to the backend.

## Testing

Backend tests:

```powershell
.\mvnw.cmd clean test
```

Frontend API tests and production build:

```powershell
cd frontend
npm ci
node --test tests/*.test.js
npm run build
```

The test suite covers readiness detection, cancellation, time limits, structured API errors, article extraction, redirects, restricted destinations and content-size limits.

**Verification:** The previous reliability and recovery updates passed 17 Java tests on the developer’s machine. The article-quality update passes ten standalone frontend API tests; its four new Java tests and production frontend build still require local verification before deployment.

## Deployment

The backend is packaged using a multi-stage Docker build and deployed as a Render Web Service. The React frontend is deployed separately.

| Setting | Value |
| --- | --- |
| Backend runtime | Docker, Eclipse Temurin JDK/JRE 25 |
| Backend port | Render-provided `PORT` |
| Backend health check | `/api/health` |
| Frontend root directory | `frontend` |
| Frontend build command | `npm ci && npm run build` |
| Frontend publish directory | `dist` |
| Frontend environment variable | `VITE_API_BASE_URL` set to the backend HTTPS URL |

## Known Limitations

- Render free-tier cold starts can delay the first request after inactivity.
- Sites requiring authentication, CAPTCHA, browser JavaScript execution or other access controls may not be extractable. The application does not bypass these controls.
- HTML extraction uses structural and link-density heuristics, so results vary with webpage structure. Pages larger than 4 MB are rejected to bound resource usage.
- Saved HTML files may omit dynamically generated or embedded content. Avoid uploading confidential files.
- Browser cancellation stops waiting for the response; already-started server work may still complete.
- This is a public web extraction project, not a fully audited production service.

## Author

**Shagufta Parveen**

Independent full-stack project demonstrating Java backend development, REST API integration, HTML processing, frontend development, security-conscious engineering, automated testing and cloud deployment.

[GitHub](https://github.com/shagufta9059)
