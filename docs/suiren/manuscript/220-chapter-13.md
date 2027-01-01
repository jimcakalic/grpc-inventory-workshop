# Chapter 13: Server-Rendered Lookup and Live Inventory Snapshots

*An additive browser-facing chapter*

::: lecture
## Learning Objectives

After this chapter, you should be able to trace a browser lookup through an HTML controller to an inventory client, explain how htmx enhances an ordinary form, distinguish the local preview from the published starter, and follow the separate workshop polling and server-sent events (SSE) path without confusing a displayed snapshot with a mutation response.

## Lecture Notes: HTML Is a Boundary Too

A browser needs something it can display and a way to ask for updates. Server-rendered HTML keeps the page's presentation on the server: a controller receives an HTTP request, asks an application boundary for an outcome, and chooses a template. The browser does not need to understand Protobuf messages or speak gRPC directly. An HTML **fragment** is just part of a page returned for insertion into an existing document, rather than a complete document with its own `html` and `body`.

**htmx** is a JavaScript library that reads attributes in HTML. For example, it can send a form with an HTTP request and replace a selected element with the HTML response. It enhances HTML; it does not turn the browser into an inventory service or guarantee that a backend is available. **SSE** is a separate HTTP mechanism for a server to send a sequence of named events to a browser over a long-lived response. It is one-way from server to browser; a form or other request is still needed for browser-to-server actions.

### Minimal Web Prerequisites

HTTP exchanges a request and a response. A method expresses the request's intended semantics: `GET` retrieves a representation and should not request a state change; `POST` submits data for server-defined processing and is not inherently idempotent. A response carries a status: for example, `200` indicates success, `400` a client request problem, and `500` a server failure. A successful response does not by itself prove a later display is fresh.

HTML describes elements such as forms, buttons, and headings. The browser parses it into a document object model (DOM), a tree that scripts can inspect or change. An `id` identifies one element in that document. A full-page response replaces the displayed document through navigation; a fragment response is partial HTML that a script inserts into a chosen place in the existing DOM. A fragment must fit its target and swap operation; it is not automatically a complete page.

People may double-click, refresh, resubmit a form, or retry after a timeout; intermediaries or client code can also retry under their own policies. A timeout does not establish whether the server completed an action. Idempotency means repeating the same operation has the same intended effect as performing it once, not that only one request is sent. For mutations, design and test a server-side idempotency contract, including how a stable key is reused and how long it is retained; disabling a button alone cannot guarantee it. This chapter's preview lookup is read-only even though its enhanced route uses `POST`.

### Three Different Starting Points

| Source | What exists | What this chapter can demonstrate |
| :--- | :--- | :--- |
| Released `suiren-starter` at `2463dac9d5e397547709e31cae6c1010d1f1b670` | One `org.suiren` Maven module and the intentionally unfinished unary lookup exercise; **no web scaffold** | The Chapter 1 contract and a design exercise, not the preview page or its run command |
| Separate **unpublished local working tree** of the starter | A small Spring application, fixed-data local gRPC example, lookup controller, and templates | The optional browser walkthrough below, if this exact working version is supplied; the adapter exercise still starts unfinished |
| Separate workshop at `19ad164f0c0abd20fa2ef8ae2f99d3d083a97120` | A `com.workshop.*` reactor with a polling client and htmx + SSE dashboard | A reference implementation to inspect or run by following its own README |

![Figure 13.1: The unpublished starter lookup and the separate workshop snapshot path.](../figures/ch13-browser-boundaries.svg)

The preview is not an upgrade included in the pinned release. Until it is separately published or otherwise supplied, its files and commands are **unavailable on the pinned starter checkout**. Do not silently switch revisions or copy workshop packages into the starter. The workshop is a different repository and its dashboard is not the starter lookup page. The repository coordinates and checkout instructions are in Technical Requirements & Environment Setup.

> **Version and Contract.** The unpublished starter preview loads htmx `2.0.8`; the pinned workshop loads `1.9.12` and its SSE extension. Neither is described here as using 4.x. Verify the actual assets and their versions in the checkout you run.
>
> For a proposed migration, the htmx authors' [4.0 migration guide](https://four.htmx.org/docs/get-started/migration) says 4.x uses `fetch()` instead of `XMLHttpRequest`, requires explicit `:inherited` for attributes intended to propagate to descendants by default, and swaps error responses by default, unlike 2.x. Verify inherited targets, event listeners, extensions, and error fragments against the actual 4.0.0 configuration and exercise both success and failure responses before upgrading. These are migration observations, not claims about the existing pins.

### A Form With and Without htmx

In the unpublished local starter, `org.suiren.web.InventoryLookupController` serves `GET /` as the initial full page and `GET /lookup` as a full-page lookup. `POST /lookup` returns only `fragments/lookup-result :: result`. Both lookup routes use the same presentation logic and the `InventoryClient` boundary; the controller owns neither gRPC transport nor inventory state.

The form in `src/main/resources/templates/lookup.html` declares both an ordinary HTML route and an enhancement:

```{.html .numberLines}
<form method="get" action="/lookup" hx-post="/lookup"
      hx-target="#lookup-result" hx-swap="outerHTML">
    <label for="sku">SKU</label>
    <input id="sku" name="sku" type="text" maxlength="64" required>
    <button type="submit">Look up stock</button>
</form>
```

This excerpt omits the template's `autocomplete` and Thymeleaf value attributes for clarity. The page loads htmx `2.0.8` from a CDN. When JavaScript and that script are available, submitting sends the form fields by `POST /lookup`; `hx-target` selects the element with ID `lookup-result`, and `outerHTML` replaces the element itself with the response. The returned fragment has the same ID, so a later lookup has a target too. Its `role="status"` and `aria-live="polite"` provide a place to announce changes to assistive technology.

With JavaScript disabled or the CDN script unavailable, the browser uses the normal `method="get"` and `action="/lookup"`; the server responds with the complete page. This is **progressive enhancement**, not an offline guarantee: the local application must still be running and reachable. Loading code from a third-party CDN also adds a network and supply-chain dependency; a deployment can consider a locally served, pinned asset and an appropriate content-security policy. Do not assume the reference workshop's CDN versions match the starter's.

A URL identifies the HTTP endpoint being addressed; the request method describes the intended operation. Here the ordinary form puts the SKU in the GET query string, while the enhanced form sends it in the POST body. This difference is a presentation choice in the preview, not a change to inventory: both routes perform a read-only lookup. Query strings can appear in browser history and server logs, so avoid placing secrets or sensitive identifiers there. Neither method makes the result current forever, and an HTTP response can fail independently of the gRPC operation underneath it.

Keeping both routes thin gives a test a useful seam. A controlled `InventoryClient` can return a known outcome while a web test checks the response shape and escaped text without starting a network listener. That verifies how the controller presents the chosen outcome, not whether a real remote server is reachable. A separate local run or integration test provides evidence about the transport and wiring; these observations complement the unchanged Chapter 1 contract cases.

The input's `required` and `maxlength="64"` assist ordinary browser users, but HTTP clients can bypass browser checks. The controller strips surrounding whitespace and rejects an empty SKU or one longer than 64 characters before calling `InventoryClient`. It presents found, missing, unavailable, and exercise-pending outcomes. The fragment at `templates/fragments/lookup-result.html` uses `th:text` for the message, so a submitted SKU rendered as part of that message is escaped as text rather than interpreted as markup. Escaping is context-specific: do not replace `th:text` with unescaped HTML or assume it alone secures every URL, attribute, script, or later feature.

![The target and swap lifecycle for a server-rendered lookup.](../figures/htmx-target-swap-lifecycle.svg)

### Worked Walkthrough: One Local Lookup

These steps require the **separately supplied, unpublished local starter working tree** described above. They do not work on the released `2463dac` checkout until the scaffold is separately published or supplied. Use Java 21 and Maven as described in Technical Requirements; ensure local web port `8080` and the example gRPC port `9091` are free. From that local starter's root, start the application:

```{.bash .numberLines}
mvn spring-boot:run
```

Open `http://localhost:8080/` and submit `SKU-42`. Initially the Chapter 1 adapter throws its dedicated not-implemented exception, and the page reports that the exercise is pending. This is not a missing product and does not mean the example server's fixed data is absent. Complete and test the Chapter 1 `GrpcInventoryClient.lookupStock` exercise, restart the application, and submit `SKU-42` again: the result should report **7 units available**. The local example server answers from fixed demonstration data; this is not a mutable stock store, a deployed service, or evidence of a workshop dashboard. Stop the application with Ctrl+C. Running the application does not replace the unchanged Chapter 1 contract tests.

Follow the completed request in order:

1. The browser requests `GET /`; the controller returns the `lookup` template and the initial result placeholder. No inventory lookup is needed to show the form.
2. With htmx loaded, submitting `SKU-42` sends `POST /lookup`. The controller validates the text, calls `InventoryClient.lookupStock`, and receives a domain-facing outcome. The implemented gRPC adapter talks to the local example server; the browser does not.
3. The server renders the result fragment with escaped text. htmx replaces `#lookup-result` with that fragment. Without htmx, the ordinary `GET /lookup?sku=SKU-42` instead renders a complete page containing the same kind of result.

For a concrete safety check after completing the exercise, submit a short markup-like SKU such as `<b>test</b>`: it should be displayed as text in the missing-result message, not as a bold element. The 64-character boundary is checked on the server as well as in the form. A missing or unavailable outcome is different from the pending exercise; test each with a controlled client rather than inferring all cases from one `SKU-42` success.

### The Pinned Workshop: Poll, Publish, Stream, Append

The workshop's `inventory-client` uses a different path. `InventorySnapshotPollingLifecycle` periodically invokes the gRPC server-streaming `ListProducts` through its client transport; the configured default interval is three seconds and it avoids starting a second poll while one is in flight. As `ProductRecord` responses arrive, it publishes them to `InventorySnapshotFeed`. The feed keeps the latest observed version for each serving-pod/SKU pair, notifies subscribers for a new or higher version, and replays its current entries when a subscriber joins.

`InventoryDashboardController` renders `dashboard.html` for `GET /` and provides `GET /events/inventory` as `text/event-stream`. It subscribes an SSE emitter to the feed, sends named `snapshot` events containing HTML, and registers subscription cleanup on completion, timeout, and error. The rendered SKU, product name, and serving-pod text are escaped with Spring's `HtmlUtils.htmlEscape`; numeric values are rendered as numbers. The browser receives HTML over HTTP; the Java client, not the browser, makes the gRPC calls.

The pinned `dashboard.html` loads htmx **1.9.12** and its matching SSE extension from `unpkg.com`. Its relevant element is:

```{.html .numberLines}
<div class="card" hx-ext="sse" sse-connect="/events/inventory"
     sse-swap="snapshot" hx-swap="beforeend">
  <h2>Live inventory snapshots</h2>
  <p>Waiting for shard snapshots from the gRPC inventory stream...</p>
</div>
```

The extension connects to the HTTP event stream and handles events named `snapshot`; `beforeend` appends each event's HTML inside the card. These are **polled snapshots**, not the immediate return value of a mutation. A successful command and the next displayed update are separate observations; failed polling, a disconnected browser, or a stale feed can delay or prevent an update. The three-second interval is not a delivery deadline. The page is an accumulating display, not a reconciled current-stock table: every changed version appends another article, so a long session can grow the DOM without bound. Deletion or bounded history would need an explicit design; do not assume either is implemented.

On a stream interruption the browser may reconnect; the feed can replay its current in-memory entries to a new subscription. This is useful for resuming a display, but it does not promise exactly-once delivery, complete history, or removal of stale entries. Replays can append repeated articles. The controller's cleanup callbacks remove subscriptions on the corresponding terminal events, but a production design would still need to consider disconnect detection, resource limits, error visibility, and reconnection behavior. If the CDN or JavaScript is unavailable, the workshop's SSE enhancement does not run; unlike the starter lookup form, the dashboard has no equivalent full-page live-update fallback.

### Worked Evidence: Feed, Polling, and the Browser

The workshop's small tests let you examine parts of this path without running the cluster. In the **separate workshop checkout** at the pinned revision above, run this from its repository root with Java 21 and Maven 3.9:

```{.bash .numberLines}
mvn -B -pl inventory-client -am \
  -Dtest=InventorySnapshotFeedTest,InventorySnapshotPollingLifecycleTest,\
InventoryDashboardControllerTest \
  -Dsurefire.failIfNoSpecifiedTests=false test
```

The `-am` option builds prerequisite modules; `surefire.failIfNoSpecifiedTests=false` allows those modules to have no test matching this particular selection. It does not skip a failure in a selected test. This is a focused `test`-phase run, not the complete `verify` quality gate. Find the three named classes in `inventory-client/src/test/java/com/workshop/inventory/client/` and compare their assertions with the following observations. The command at the pinned revision exercises only the tests that exist there.

1. `InventorySnapshotFeedTest` publishes a version, repeats it, publishes an older version, and asserts that the first subscriber received only the first one. A second subscriber receives the latest recorded value; after an advancing version, both receive it. Closing the first subscription twice prevents it from receiving the next update. These assertions establish the selected feed behavior, not a browser reconnect or an authoritative inventory history.
2. `InventorySnapshotPollingLifecycleTest` captures a scheduled callback with controlled collaborators. Its overlapping-poll case invokes that callback twice while the first call remains active and verifies one `listProducts` invocation; stopping also cancels the active call. This is evidence for the simulated lifecycle ordering, not a measurement that a real network poll arrives every three seconds.
3. At the pinned revision, `InventoryDashboardControllerTest` checks the dashboard view name and that an emitter is created, then publishes products and completes the emitter; it does **not** assert the event name or serialized HTML.

The working-tree addition can be run from a checkout containing the updated test:

```{.bash .numberLines}
mvn -B -pl inventory-client -am \
  -Dtest=InventoryDashboardControllerTest \
  -Dsurefire.failIfNoSpecifiedTests=false test
```

This MockMvc test preloads a feed and requests `/events/inventory`; it asserts the `text/event-stream` response, the `snapshot` event, escaped SKU/name/pod text, and selected numeric fields. This is server-side HTTP serialization evidence, not proof that a browser received, inserted, or reconnected to the event. To examine the remaining browser boundary, add a browser test or perform the optional live walkthrough below: observe htmx insertion, disconnect and reconnect, and inspect the rendered DOM. Record which evidence you actually obtained. Neither a feed replay nor a serialized HTTP response establishes CDN availability, delivery through a proxy, or detection of every disconnect.

For a live reference walkthrough, use the pinned workshop's [Quick Start](https://github.com/jimcakalic/grpc-inventory-workshop/blob/19ad164f0c0abd20fa2ef8ae2f99d3d083a97120/README.md#quick-start-intellij--local-maven) in its own clone. It builds the reactor, starts the registry, three shards, and two clients, then opens `http://localhost:8085/` and `http://localhost:8086/`. The stores start empty; the README's `grpcurl` examples seed the owning shards, and the dashboards can show snapshots on a subsequent poll. Follow its prerequisites and port assignments, and stop those processes as directed. The workshop registry uses web port `8080` by default, so do not simultaneously start it on the same host and port as the local starter preview. Nothing in this chapter starts those components for you.

### Worked Design: From a Shard Interruption to the Display

Consider a **proposed observation**, not a completed run. In a disposable three-shard workshop, `SKU-43` maps to shard 0 as calculated in Chapter 8. Suppose an initial observation records its available stock as 5 and version as 2, served by `inventory-0`. To restore that state using the workshop's snapshot recovery, an appropriate journal must have been enabled, retained, and successfully replayed; the Kubernetes manifests use in-memory state by default. Choose a separate SKU on another shard as a control, and record the actual configuration and baseline before drawing conclusions.

A shutdown and replacement cross several boundaries. The registry may observe the old heartbeat stream end and publish removal; alternatively a silent interruption can require expiry and a later sweep. A client must receive and apply the discovery update before a subsequent pick reflects it. An already selected call need not disappear immediately. The old owner must be stopped or fenced before a replacement writes; a registry update alone is not fencing. Record process identity and timestamps rather than assuming that a reused logical name identifies the same process.

Chapter 9's per-shard `MultiplexedSession` can report interruption, fail selected pending futures, and schedule a reconnect. A matching ready endpoint is needed for a useful new session. Record each command's correlation ID, logical idempotency key, and actual outcome in protected diagnostic notes: a failed future does not reveal whether the old server committed the mutation. Do not retry an uncertain subtraction as though it never ran. A new stream neither replays the prior command nor proves restoration of its stock or retry history.

The dashboard follows a **separate** path: periodic `ListProducts` calls use the client transport, and an unpinned pick can select a ready endpoint without targeting the affected SKU. A later poll must actually observe the relevant shard and product. For the same `servedByPod` and SKU, the feed publishes a newly observed record only when its version is higher than the value it retained. A replay to a new SSE subscriber can send the retained value again; the browser's `beforeend` then appends another article. Consequently, seeing an article after a reconnect does not establish that the replacement supplied new data.

Suppose the restored product remains at version 2: the old feed entry may remain and no advancing update is required. If an in-memory replacement recreates the same logical identity with an equal or lower version, the client can also retain the older entry instead of publishing that observation. For an illustrative later successful mutation, a directly observed version 3 on the replacement, followed by a matching poll result, named SSE event, and newly inserted browser article, would support a stronger—but still bounded—claim. Check the process and version at each step; a timestamped displayed value is not proof of durable recovery or an atomic view of all shards.

Before any authorized live investigation, specify a disposable environment, owned resources, a bounded observation period, a control, safe stop conditions, and restoration/cleanup. Design a ledger with rows for the baseline state, endpoint removal and replacement, session outcome, restored state, later mutation, poll, SSE, and browser. Mark an unavailable observation **not run** or inconclusive. The separate tests in Chapters 8–9 and **Worked Evidence** check selected pieces; none alone establishes this combined sequence. This design exercise requires no deployment or interruption.

### Distilled Mechanics: Choose the Boundary

| Boundary | Request or event | Result and limitation |
| :--- | :--- | :--- |
| Starter browser → web controller | Ordinary `GET /lookup` | Full page; works without htmx while the local application is reachable |
| Starter browser → web controller | Enhanced `POST /lookup` | Escaped HTML fragment replaces `#lookup-result`; depends on JavaScript and the loaded htmx asset |
| Starter web controller → client → local example | `InventoryClient` lookup followed by gRPC | Fixed demo data after the learner completes the adapter; not live mutable inventory |
| Workshop client → shards → feed | Periodic `ListProducts` responses | Observed product versions, not a mutation reply or guaranteed current state |
| Workshop controller → browser | Named SSE `snapshot` HTML events | Appended display; reconnect, replay, and growth require careful interpretation |

### Trade-Offs and Limits

For a modest server-owned form, htmx can keep rendering and validation close to the server and avoid a separate client-side application for a fragment swap. The cost is an HTML contract between routes and page targets, reliance on the enhancement script for the enhanced path, and server work for rendering. SSE offers a simple server-to-browser update stream, but each connection consumes resources and must have a failure and growth policy.

React or Angular can be useful when a team needs sophisticated client-side interaction, substantial local state, offline workflows, or an established frontend ecosystem. They also introduce client-side application code and integration choices; they can consume HTTP APIs and do not inherently require the browser to call gRPC. Either approach can be accessible, secure, or maintainable when designed and tested appropriately. Choose based on the interaction, team skills, deployment, and failure requirements rather than assuming one framework is universally better or that htmx removes backend complexity.

[React](https://react.dev/learn/start-a-new-react-project) is a UI library commonly combined with other tooling or a framework for application concerns; [Angular](https://angular.dev/overview) is a more integrated web framework with its own tools and APIs. Neither distinction determines whether a particular application needs server rendering, works offline, handles reconnects, or is accessible. Those remain design, integration, and testing responsibilities; both ecosystems can support server rendering.

![Server-rendered fragment and single-page application request loops.](../figures/htmx-fragment-vs-spa-loop.svg)

### Common Pitfalls and Rapid Diagnosis

| Symptom or risk | Diagnose and respond |
| :--- | :--- |
| A mutation runs twice after a double submission or uncertain response | Inspect request attempts and server outcomes; use a stable idempotency key and server-side duplicate handling. UI disabling is helpful feedback, not a correctness boundary. |
| A validation or error response does not appear, or unexpectedly replaces content | Inspect status, response body, target, version and swap configuration in browser developer tools. Test error HTML as well as success; 2.x and 4.x have different defaults. |
| An update lands in the wrong place or a later swap cannot find its target | Inspect the live DOM for duplicate `id` values and verify the replacement retains the expected unique target. |
| Templates decide stock or eligibility rules | Trace the decision back to the application or domain boundary; render its outcome rather than duplicating business rules in presentation. |
| A cache returns a fragment as a full page, or leaks a personalized result | Check response headers and cache keys. If one URL varies its representation by `HX-Request`, send an appropriate `Vary: HX-Request`; choose explicit `Cache-Control` for sensitive or user-specific responses. Separate routes may avoid that particular variation but still need a caching policy. |

> **Where to Go Next.** Compare [SSE](https://developer.mozilla.org/en-US/docs/Web/API/Server-sent_events/Using_server-sent_events) with [WebSockets](https://developer.mozilla.org/en-US/docs/Web/API/WebSockets_API) when choosing one-way updates or bidirectional communication. Add minimal client scripting only where an interaction needs it, and test its failure and accessibility behavior. Study [CSP](https://developer.mozilla.org/en-US/docs/Web/HTTP/Guides/CSP) and [CSRF defenses](https://cheatsheetseries.owasp.org/cheatsheets/Cross-Site_Request_Forgery_Prevention_Cheat_Sheet.html) before deploying authenticated mutations. For an upgrade, read the [2.x-to-4.x migration guide](https://four.htmx.org/docs/get-started/migration) and test the actual application and extensions.

### Recap

- The released pinned starter has no web scaffold; the local starter preview is unpublished and separate from the workshop.
- The preview's ordinary GET returns a page; htmx POST returns an escaped fragment, and the adapter exercise must be completed before the fixed `SKU-42` lookup reports 7.
- The workshop polls gRPC into a feed, emits named SSE snapshots, and appends HTML in the browser. Snapshot arrival is not mutation acknowledgement or proof of freshness.
- CDN availability, escaping, disconnection, replay, and unbounded appended history are explicit design concerns.

### Further Reading & References

* The pinned workshop's [README Quick Start](https://github.com/jimcakalic/grpc-inventory-workshop/blob/19ad164f0c0abd20fa2ef8ae2f99d3d083a97120/README.md#quick-start-intellij--local-maven) and `inventory-client` source: `InventorySnapshotPollingLifecycle`, `InventorySnapshotFeed`, `InventoryDashboardController`, and `templates/dashboard.html`.
* The separately supplied unpublished starter working tree: `org.suiren.web.InventoryLookupController`, `templates/lookup.html`, and `templates/fragments/lookup-result.html`; not present at released commit `2463dac`.
* htmx authors. [htmx documentation](https://htmx.org/docs/) and [SSE extension documentation](https://htmx.org/extensions/sse/); consult the version matching the application being studied.
* React authors. [Start a New React Project](https://react.dev/learn/start-a-new-react-project); Angular authors. [What is Angular?](https://angular.dev/overview). Consult the versions used by your team.
* MDN Web Docs. [Using server-sent events](https://developer.mozilla.org/en-US/docs/Web/API/Server-sent_events/Using_server-sent_events) and [Form element](https://developer.mozilla.org/en-US/docs/Web/HTML/Element/form).
* Thymeleaf authors. [Using Thymeleaf: text and escaping](https://www.thymeleaf.org/doc/tutorials/3.1/usingthymeleaf.html#text-and-escaping).
:::

## Check Your Intuition
*(Answers and reasoning appear in Appendix B.)*

1. What happens when the local starter lookup form is submitted without htmx, and which route returns the full page?
2. Why does the preview initially report a pending exercise even though the example server has `SKU-42` data?
3. Does a workshop SSE `snapshot` event acknowledge a particular mutation or guarantee the freshest inventory? Why not?
4. What two problems can arise from reconnecting to the workshop dashboard while it uses `beforeend`?
5. Would you choose server-rendered HTML with optional htmx, React, or Angular for the lookup form and for a separate offline, multi-step editor? Give a reason and a cost for each choice; what must still be designed?

## Cleanroom Brief

Design a browser-facing lookup around the existing `org.suiren` client contract without leaking Protobuf types into the page or changing the original Chapter 1 grading tests. Treat the released starter, the unpublished local preview, and the pinned workshop as separate starting points. Add no live feed merely by claiming that one exists.

## Invariants

- Preserve the plain HTML GET path when adding an htmx fragment path; validate input on the server, not only in the browser.
- Render untrusted SKU and result text escaped in the appropriate HTML context.
- Keep the example's fixed data distinct from mutable workshop inventory; do not interpret a snapshot as a command acknowledgement.
- Keep any proposed SSE lifecycle, reconnect policy, and bounded display behavior explicitly labeled as new work.

## Portable Prompt Contract

```text
Task: Design a server-rendered lookup and a separate snapshot display.
Invariants: Preserve the original lookup grading tests and escape displayed text.
Constraints: Distinguish the published starter, unpublished preview, and workshop.
Verification: Test full-page and fragment routes, input boundaries, and disconnects.
```

## Applied Exercise: Trace and Improve the Display

Draw two separate request diagrams: the local preview's full-page/fragment lookup and the workshop's `ListProducts` → feed → SSE → browser path. Label each process, protocol, data shape, and failure boundary. Then propose a bounded workshop display that shows one current article per pod/SKU rather than accumulating versions. Specify a safe HTML target identity, how text is escaped, how a reconnect/replay updates an existing item, what happens to items absent from later polls, and how the page signals stale or disconnected data. The existing per-product events do not by themselves define an authoritative full-list completion or deletion event; specify and implement an explicit protocol if your design needs one. This is new exercise work, not a description of the current dashboard.

If the unpublished starter is not supplied, perform the lookup portion as a design and test plan against the published `InventoryClient` interface; do not run the preview command or claim the controller exists. If it is supplied, use controlled `InventoryClient` outcomes to add tests in your own copy for the two response shapes, blank and over-64-character input, pending and unavailable outcomes, and markup-like input. Keep the Chapter 1 grading tests unchanged.

For the workshop route, run the focused tests in **Worked Evidence** and write an evidence ledger: name one assertion about feed replay and one about a poll in flight. If a checkout containing the additional MockMvc test is available, run it and record its assertion about the serialized `snapshot` event and escaped HTML; otherwise mark that evidence **not run** and describe the assertion as a proposed check. Then name one browser assertion those tests do not make and explain why it needs a browser test or live observation. The additional MockMvc test is not part of the pinned revision; do not attribute its assertions to that checkout or equate HTTP serialization with browser receipt, insertion, or reconnect behavior.

## Applied Exercise: Design a Shard-Recovery Evidence Ledger

Using the proposed observation above, build a ledger of sources, times, expected observations, and inconclusive outcomes from baseline through replacement and browser display. Explain how you would distinguish retained version 2 from a newly observed version 3, and why reconnecting a command session does not prove a poll or browser update. Include ownership, safe cleanup, and a control. Identify which claims the separate tests support; mark all unobserved live results **not run**. Compare your reasoning with Appendix B.

## Prompt Clinic (Common Trap)

Do not ask an assistant to “make the page live” without specifying whether the source is a mutation response or a separately polled snapshot, how disconnects are shown, and how old elements are bounded. Do not infer server-side validation from a browser input attribute or safe HTML from a successful lookup.

## Tiered Hints

1. Trace the plain form's method and action before reading its `hx-*` attributes.
2. Identify the owner of the gRPC call and the owner of each HTTP response.
3. Compare a new feed subscription's replay with the dashboard's append operation; decide what evidence is missing for safe deletion.

## Verification Gate

Report which repository and revision or supplied working tree you inspected. In a supplied local preview, first check the pending message before completing the adapter. Then complete it, run the unchanged Chapter 1 tests, restart the application, and check `SKU-42` → 7, full-page GET with JavaScript disabled, fragment POST with htmx enabled, and escaped markup-like input; stop the preview when finished. On the released pinned starter alone, report those runtime checks as unavailable, not passed. For the workshop, follow its README only if its prerequisites are available; observe seeded snapshots, then interrupt the event connection and inspect reconnect/replay and accumulating articles. Record observed behavior and any tests you added for your own proposed display; a diagram or a successful lookup does not verify its disconnect or bounded-growth policy.