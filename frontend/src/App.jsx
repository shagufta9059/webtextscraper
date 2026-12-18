
import { useState, useRef, useEffect } from "react";
import "./App.css";
import { probeBackend, waitForBackend, requestExtraction, recoveryActions, scrapePath } from "./extractionApi.js";

const API_BASE_URL = (import.meta.env.VITE_API_BASE_URL || "").replace(/\/$/, "");
const MAX_FILE_BYTES = 4_000_000;

function App() {
  const [url, setUrl] = useState("");
  const [result, setResult] = useState(null);
  const [phase, setPhase] = useState("");
  const loading = phase !== "";
  const [error, setError] = useState("");
  const [failure, setFailure] = useState(null);
  const [slowRequest, setSlowRequest] = useState(false);
  const recovery = recoveryActions(failure);
  const [copied, setCopied] = useState(false);

  const inputRef = useRef(null);
  const requestRef = useRef(null);
  const copyTimerRef = useRef(null);

  useEffect(() => {
    const warmup = new AbortController();
    // A single best-effort wake-up when a real visitor opens the frontend.
    probeBackend(API_BASE_URL, warmup.signal, 90_000).catch(() => {});
    return () => {
      warmup.abort();
      requestRef.current?.abort();
      clearTimeout(copyTimerRef.current);
    };
  }, []);

  async function runExtraction(path, options, context = {}) {
    if (requestRef.current) return;
    const controller = new AbortController();
    requestRef.current = controller;
    setPhase("starting");
    setSlowRequest(Boolean(context.slow));
    setFailure(null);
    setError("");
    setResult(null);
    clearTimeout(copyTimerRef.current);
    setCopied(false);

    try {
      await waitForBackend(API_BASE_URL, controller.signal);
      controller.signal.throwIfAborted();
      setPhase("extracting");
      const data = await requestExtraction(API_BASE_URL, path, options, controller.signal);
      controller.signal.throwIfAborted();
      setResult(data);
    } catch (err) {
      if (controller.signal.aborted) {
        setError("Request cancelled.");
      } else {
        setError(err.message || "Something went wrong.");
        setFailure({ ...context, code: err.code });
      }
    } finally {
      if (requestRef.current === controller) {
        requestRef.current = null;
        setPhase("");
      }
    }
  }

  function extractText(event) {
    event.preventDefault();
    if (requestRef.current) return;
    const raw = url.trim();
    if (!raw) {
      setError("Please enter a website URL.");
      return;
    }
    const websiteUrl = /^[a-z][a-z0-9+.-]*:\/\//i.test(raw) ? raw : `https://${raw}`;
    try {
      const parsed = new URL(websiteUrl);
      if (!["http:", "https:"].includes(parsed.protocol) || parsed.username || parsed.password) {
        throw new Error();
      }
    } catch {
      setError("Please enter a valid HTTP or HTTPS website URL.");
      return;
    }
    submitUrl(websiteUrl);
  }

  function submitUrl(websiteUrl, slow = false) {
    runExtraction(scrapePath(slow), {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ url: websiteUrl }),
    }, { url: websiteUrl, slow });
  }

  function extractSavedFile(event) {
    const file = event.target.files?.[0];
    event.target.value = "";
    if (!file || requestRef.current) return;
    if (!/\.html?$/i.test(file.name) || file.size === 0 || file.size > MAX_FILE_BYTES) {
      setError("Choose a non-empty .html or .htm file no larger than 4 MB.");
      return;
    }
    const body = new FormData();
    body.append("file", file);
    runExtraction("/api/extract-html", { method: "POST", body }, { file: true, url: failure?.url });
  }

  async function copyText() {
    if (!result?.text) return;

    try {
      await navigator.clipboard.writeText(result.text);
      setCopied(true);

      clearTimeout(copyTimerRef.current);

      copyTimerRef.current = setTimeout(() => {
        setCopied(false);
      }, 2000);

    } catch {
      setError("Could not copy text to clipboard.");
    }
  }

  function focusInput() {
    inputRef.current?.focus();

    inputRef.current?.scrollIntoView({
      behavior: "smooth",
      block: "center",
    });
  }

  return (
    <div className="site">

      <header className="navbar">
        <div className="nav-container">

          <a className="brand" href="#home">
            <span className="brand-mark">W</span>
            <span>WebTextScraper</span>
          </a>

          <nav className="nav-links">
            <a href="#features">Features</a>
            <a href="#how-it-works">How it Works</a>
            <a href="#developer">Developer</a>
          </nav>

          <button
            className="get-started"
            type="button"
            onClick={focusInput}
          >
            Get Started
          </button>

        </div>
      </header>

      <main id="home">

        <div className="hero">

          {/* URL to Text icon */}
          <div className="hero-icon">
            <svg
              width="80"
              height="46"
              viewBox="0 0 80 46"
              fill="none"
              stroke="currentColor"
              strokeWidth="2.5"
              strokeLinecap="round"
              strokeLinejoin="round"
              role="img"
              aria-label="URL to Text"
            >
              {/* Link icon */}
              <g transform="translate(0, 11)">
                <path d="M10 13a5 5 0 0 0 7.5.5l3-3a5 5 0 0 0-7.07-7.07l-1.72 1.71" />
                <path d="M14 11a5 5 0 0 0-7.5-.5l-3 3a5 5 0 0 0 7.07 7.07l1.71-1.71" />
              </g>

              {/* Arrow */}
              <path d="M30 23h16M40 17l6 6-6 6" />

              {/* Document icon */}
              <rect
                x="54"
                y="8"
                width="22"
                height="30"
                rx="3"
              />

              <path d="M60 16h10M60 23h10M60 30h7" />
            </svg>
          </div>

          <h1>
            Extract web text with{" "}
            <span className="gradient-text">ease.</span>
          </h1>

          <p className="hero-description">
            Turn public webpages into clean, readable text.
            Fast, simple and distraction-free.
          </p>

          <form
            className="search-form"
            onSubmit={extractText}
            id="extract"
          >
            <div className="url-field">

              <svg
                width="22"
                height="22"
                viewBox="0 0 24 24"
                fill="none"
                stroke="currentColor"
                strokeWidth="2"
                strokeLinecap="round"
                strokeLinejoin="round"
              >
                <path d="M10 13a5 5 0 0 0 7.5.5l3-3a5 5 0 0 0-7.07-7.07l-1.72 1.71" />
                <path d="M14 11a5 5 0 0 0-7.5-.5l-3 3a5 5 0 0 0 7.07 7.07l1.71-1.71" />
              </svg>

              <input
                ref={inputRef}
                type="text"
                inputMode="url"
                autoComplete="url"
                maxLength={2048}
                disabled={loading}
                placeholder="Enter website URL (e.g. https://example.com)"
                value={url}
                onChange={(event) => {
                  setUrl(event.target.value);
                  setError("");
                  setFailure(null);
                }}
                required
                aria-label="Website URL"
              />

            </div>

            <button
              className="extract-btn"
              type="submit"
              disabled={loading}
            >
              {phase === "starting" ? "Connecting..." : loading ? "Extracting..." : "Extract Text"}
              {!loading && <span aria-hidden="true">→</span>}
            </button>

          </form>

          {error && (
            <p className="error-message" role="alert">
              {error}
            </p>
          )}

          {!loading && (recovery.retry || recovery.upload) && (
            <div className="recovery-panel">
              <div className="recovery-actions">
                {recovery.retry && (
                  <button className="cancel-btn" type="button" onClick={() => submitUrl(failure.url, true)}>
                    Retry with more time
                  </button>
                )}
                {failure.url && (
                  <a href={failure.url} target="_blank" rel="noopener noreferrer">Open original page ↗</a>
                )}
              </div>
              {recovery.upload && (
                <details className="html-fallback">
                  <summary>Extract from saved HTML instead</summary>
                  <p>Open a page you are allowed to read, press Ctrl+S (or Cmd+S), and save it as HTML.
                    Upload the .html file here (up to 4 MB). We extract its text without visiting the website.
                    Do not upload private or sensitive pages.</p>
                  <input
                    type="file"
                    accept=".html,.htm,text/html"
                    aria-label="Choose saved HTML file"
                    onChange={extractSavedFile}
                    disabled={loading}
                  />
                </details>
              )}
            </div>
          )}

        </div>

        <section className="result-card" aria-live="polite">

          <div className="result-topbar">

            <div className="result-heading">
              <span className="result-icon">▤</span>
              <h2>Extracted Text</h2>
            </div>

            <button
              className="copy-btn"
              type="button"
              onClick={copyText}
              disabled={!result?.text}
            >
              <span aria-hidden="true">
                {copied ? "✓" : "▢"}
              </span>

              {copied ? "Copied!" : "Copy Text"}
            </button>

          </div>

          <div className="result-body">

            {loading ? (
              <div className="empty-state">
                <div className="spinner" />

                <h3>{phase === "starting" ? "Connecting to the server..." : "Extracting your text..."}</h3>
                <p>{phase === "starting"
                  ? "The free server may be asleep. The first request can take about a minute."
                  : slowRequest
                    ? "Giving the website more time to respond."
                    : "Reading and cleaning the webpage. This usually takes a few seconds."}</p>
                <button className="cancel-btn" type="button" onClick={() => requestRef.current?.abort()}>
                  Cancel
                </button>
              </div>

            ) : result ? (

              <div className="text-content">
                <h3>{result.title || "Webpage content"}</h3>
                {result.truncated && <p className="result-notice">Showing the first 100,000 characters.</p>}
                <p>{result.text}</p>
              </div>

            ) : (

              <div className="empty-state">
                <div className="empty-document">▤</div>

                <h3>Your extracted text will appear here.</h3>

                <p>
                  Enter a URL above and click Extract Text
                  to get started.
                </p>
              </div>

            )}

          </div>

        </section>

        <section className="features" id="features">

          <div className="feature">
            <span className="feature-icon fast-icon">ϟ</span>
            <div>
              <h3>Fast</h3>
              <p>Get text in seconds.</p>
            </div>
          </div>

          <div className="feature">
            <span className="feature-icon clean-icon">▱</span>
            <div>
              <h3>Clean</h3>
              <p>Read without clutter.</p>
            </div>
          </div>

          <div className="feature">
            <span className="feature-icon copy-icon">▢</span>
            <div>
              <h3>Copy</h3>
              <p>Save the text instantly.</p>
            </div>
          </div>

        </section>

        <section className="info-section" id="how-it-works">

          <h2>How it Works</h2>

          <p>
            Paste a public webpage URL, press Enter or click
            Extract Text, then copy the result.
          </p>

        </section>

        {/* Developer credit */}
        <footer id="developer">

          Built by{" "}

          <a
            href="https://github.com/shagufta9059/webtextscraper"
            target="_blank"
            rel="noopener noreferrer"
            style={{
              color: "#0066ff",
              fontWeight: 600,
              textDecoration: "none",
            }}
          >
            Shagufta
          </a>

        </footer>

      </main>
    </div>
  );
}

export default App;
