# Chapter 15: Controlled Experiments With Chaos

*A local workshop investigation, not a production failure drill*

::: lecture
## Learning Objectives

After this chapter, you should be able to explain why controlled fault injection complements deterministic tests and monitoring; define a steady state, hypothesis, intervention, comparison, and measurable stop conditions; conduct or design a bounded local workshop experiment; and distinguish an observation from a claim about retries, gRPC status, or failover.

## Lecture Notes: Learn From a Disturbance

### Why This Matters Before You Memorize Flags

Building a dependable service includes learning how its parts behave at timing and proxy seams, not just making the happy path work. A controlled experiment turns a specific uncertainty into evidence you can use to improve the design and its tests. It is not theater: a dramatic disruption without a hypothesis, boundaries, and a way to restore the system teaches less than a small, well-observed intervention.

A system may pass every test you wrote and still behave unexpectedly when real components interact. A deterministic test deliberately controls inputs, scheduling, or collaborators and checks a specific contract. It is an excellent way to reproduce a known boundary case: for example, an in-process inventory test can send a request and assert an exact response. It is also fast enough to run repeatedly. Its controlled environment, however, may not reproduce the process wiring, network timing, monitoring, and operator actions of a running deployment.

Monitoring answers another question: what did our instruments observe while a system was running? A latency graph, a log, and a dashboard are useful evidence, but an ordinary period of normal traffic does not establish how the system reacts to a particular disturbance. An alert that never fires may mean the system stayed healthy, the workload never exercised the condition, or the alert cannot detect the problem. A quiet graph alone cannot distinguish those explanations.

**Chaos engineering** is a disciplined experiment on a running system: describe normal behavior, predict the response to a controlled intervention, observe, stop, restore, and learn. The word “chaos” does not mean making uncontrolled changes. A useful experiment is deliberately limited and reversible. It should make a specific uncertainty visible, not maximize damage or demonstrate that a dramatic failure is possible. Tests, monitoring, and experiments reinforce one another: monitoring supplies observations, an experiment can uncover an unexpected interaction, and a deterministic regression test can preserve a newly discovered contract where practical.

Choose the least risky evidence route that can answer the question. A deterministic test is a good first choice for a reproducible status-mapping rule; a real-network integration test can check the selected TLS peer name and wiring; a bounded runtime experiment can investigate interactions during a controlled shard delay. Monitoring helps observe each route. None is automatically a substitute for the others, and an experiment should not be run merely because fault injection is available.

### From a Vague Worry to an Experiment

Start with a **steady state**: measurable behavior under a stated workload and environment, over a stated window. “The dashboard looks fine” is not a measurement. A better local baseline might be three successful read-only calls to each of two known shard ports, with each call finishing in under one second. Record the timestamp, endpoint, duration, exit code, and response or error. This small sample is a teaching threshold, not a service-level objective or statistically strong latency estimate. If the baseline fails, do not add a disturbance and then attribute the failure to it.

A **hypothesis** predicts both an intervention and an observable result. It must allow an observation to disagree with it. For example: “When only shard 1 receives a 1–2 second method delay, three direct `ListProducts` calls to that shard will each take at least one second, while three calls to shard 0 each succeed in under one second.” This is a deliberately narrow claim about six calls in one local run. A control on shard 0 helps identify a host-wide slowdown, but it shares the same machine and is not an independent production replica. It cannot remove all confounding causes.

Choose a single intervention and its **blast radius**: the set of processes, methods, data, and people that might be affected. Targeting one process does not mean targeting only one RPC. Spring watchers can intercept more than one eligible method, including work triggered by the dashboard or by existing sessions. Use disposable, non-sensitive data; pause other users and workloads. Decide in advance who stops the experiment, when it expires, and what signals require an immediate stop. If observation or control is lost, stop; uncertainty is not permission to continue.

**Restoration** is part of the design, not an afterthought. Turning off injection does not cancel a delay already in progress, erase an already thrown exception, or repair an unrelated problem. Confirm the configuration is disabled and repeat the same observations after a settling period. If the control endpoint cannot be reached, stop the owned process and investigate rather than assuming it recovered. Record failed and inconclusive runs as carefully as successful ones.

![Figure 15.1: Compare the target and control before, during, and after one bounded intervention; stop and restore if a safety condition is met.](../figures/ch15-experiment-loop.svg)

### Which Implementation Are We Studying?

The published `suiren-starter` at `2463dac9d5e397547709e31cae6c1010d1f1b670` is the small, unfinished `org.suiren` lookup exercise. It does not contain the workshop's three-shard server, Chaos Monkey configuration, or these Actuator controls. The following demonstration uses the **separate published workshop** at `19ad164f0c0abd20fa2ef8ae2f99d3d083a97120`; do not copy its implementation into the starter or claim the exercise exists there. If the workshop or a safe environment is unavailable, perform the design and evidence exercise on paper and mark the live steps not run.

In that workshop, `inventory-server` depends on Chaos Monkey for Spring Boot `4.0.0`. Its `application.yml` activates the `chaos-monkey` profile, exposes the endpoint, enables the `@Service` and `@Component` watchers, and sets `chaos.monkey.enabled` to `false`. A profile being active is therefore not the same as injection being enabled. The proxyable `InventoryGrpcService` is a watched `@Service`; its `listProducts` method delegates to the local catalog. Watchers operate through Spring's proxying and eligible method invocations, not by manufacturing network partitions. Their effect on a particular invocation and any resulting transport status must be observed, not assumed.

The versioned endpoint accepts `POST` updates to `/actuator/chaosmonkey/assaults`, `POST` to `/enable` and `/disable`, and `GET` of `/status`, `/assaults`, and `/watchers`. Crucially, updates are **partial**: a field omitted from a payload retains its old value. An old exception, process-termination, memory, or CPU setting must not be silently left active when testing latency. The steps below explicitly turn all five kinds off, inspect the result, and then enable one kind at a time. `level: 1` selects every eligible invocation for the configured request assault; it does not mean that every network packet is delayed or that an invocation is guaranteed to reach a watched proxy.

### Distilled Mechanics: Evidence at Each Boundary

| Boundary | What to observe | What it does not establish |
| :--- | :--- | :--- |
| Actuator control on shard 1 | Status, watchers, assault configuration, and successful HTTP responses | That an RPC actually hit an eligible watched method |
| Direct read-only gRPC to each shard | Endpoint, elapsed wall time, exit code, returned records or error | Dashboard routing, automatic retries, or replicated shard data |
| Server and client `/actuator/prometheus` | Deltas in call, outcome, duration, and active-stream series, with labels and timestamps | Per-SKU freshness or a guaranteed status for an injected exception |
| Dashboard and client log | Snapshot display and any refresh interruption | A complete current catalog, a mutation acknowledgement, or a fresh update on every poll |

The workshop's dashboard normally schedules a `ListProducts` poll every three seconds, avoids a second poll while one is in flight, and publishes changed product versions to an in-memory feed. An unchanged version is not republished, and a disconnected or stalled stream can leave old content on screen. The dashboard's shard-aware list call is not a guaranteed simultaneous fan-out to every shard. A direct call to each known server port is therefore a clearer comparison, but bypasses registry selection and does not by itself test the dashboard route.

Transport meters include `grpc_transport_rpc_calls_total`, `grpc_transport_rpc_outcomes_total`, `grpc_transport_rpc_duration_seconds`, and `grpc_transport_streams_active`. Compare the same `side`, `method`, and, where present, `status` labels at the beginning and end of each window. A counter delta counts observed events; a timer's sum and count can support a mean for that window, not a percentile without suitable histogram data. Server inventory-specific timers can start inside the method after proxy advice, so they need not include an injected pre-method delay. A thrown exception may also occur before those domain measurements begin. Missing or unchanged series is not proof that no call was attempted. Note the measurement boundary before comparing numbers.

### Worked Scenario: One Shard, One Intervention

This is a **proposed procedure**, not a report of an executed experiment. Commands and payload fields are checked against the pinned workshop README and Chaos Monkey `v4.0.0` source; live startup, HTTP binding, injection, and recovery are not verified here. Stop and report the actual result if your versions or outputs differ.

**Safety and setup.** Use only your own disposable local host or isolated VM, never a shared or production environment. The Actuator controls are unauthenticated. HTTP is bound to `127.0.0.1` in the commands below, but the workshop's gRPC server uses `NettyServerBuilder.forPort`, which is not a loopback-only bind. `--grpc.inventory.host=localhost` changes the advertised address, not the listener's binding. Before starting, verify host firewall and VM networking prevent any untrusted access to **all** listeners; if you cannot verify isolation, do not run. Do not publish or forward the Actuator endpoint, use Kubernetes, or expose any port publicly. `localhost` alone is not an access-control policy.

Use Java 21, Maven 3.9.16, PowerShell, `curl.exe`, and `grpcurl`; start from the pinned workshop root with its prerequisites and free ports. Check existing listeners and ownership first; do not stop another person's processes to acquire ports. Build using the workshop's `mvn -B -fae clean verify` and record its actual outcome; if the build fails, stop and diagnose. Use separate terminals for the following owned processes. The web ports bind loopback; the gRPC firewall requirement still applies. These commands start with injection disabled, as configured by the workshop.

```{.powershell .numberLines}
java -jar .\registry\target\registry-1.0.0-SNAPSHOT.jar --server.address=127.0.0.1
```

```{.powershell .numberLines}
java -jar .\inventory-server\target\inventory-server-1.0.0-SNAPSHOT.jar --server.address=127.0.0.1 --server.port=8081 --grpc.server.port=19091 --grpc.inventory.shard-id=0 --grpc.inventory.total-shards=3 --grpc.inventory.host=localhost --grpc.registry.host=localhost --grpc.registry.port=9090
```

```{.powershell .numberLines}
java -jar .\inventory-server\target\inventory-server-1.0.0-SNAPSHOT.jar --server.address=127.0.0.1 --server.port=8082 --grpc.server.port=19092 --grpc.inventory.shard-id=1 --grpc.inventory.total-shards=3 --grpc.inventory.host=localhost --grpc.registry.host=localhost --grpc.registry.port=9090
```

```{.powershell .numberLines}
java -jar .\inventory-server\target\inventory-server-1.0.0-SNAPSHOT.jar --server.address=127.0.0.1 --server.port=8083 --grpc.server.port=19093 --grpc.inventory.shard-id=2 --grpc.inventory.total-shards=3 --grpc.inventory.host=localhost --grpc.registry.host=localhost --grpc.registry.port=9090
```

Wait for the registry to log all three registrations; then start one dashboard client in another terminal. A second client is not required for this experiment.

```{.powershell .numberLines}
java -jar .\inventory-client\target\inventory-client-1.0.0-SNAPSHOT.jar --server.address=127.0.0.1 --server.port=8085 --grpc.registry.host=localhost --grpc.registry.port=9090 --grpc.client.total-shards=3
```

The stores start empty. Before enabling injection, use the three seed commands in the pinned [Quick Start](https://github.com/jimcakalic/grpc-inventory-workshop/blob/19ad164f0c0abd20fa2ef8ae2f99d3d083a97120/README.md#quick-start-intellij--local-maven); `demo-2` belongs to shard 0 and `demo-0` to shard 1. These are one-time mutations on disposable data; thereafter use only read-only probes. A direct empty list can succeed but would give less evidence about which shard answered. The dashboard at `http://127.0.0.1:8085/` is supplementary, not the measurement oracle.

**Baseline.** In a separate PowerShell terminal at the workshop root, inspect shard 1's status, configuration, and watchers, then the comparison shard's status. Throughout this procedure run the control commands **one request at a time**, not as a pasted batch: a here-string and its piped command form one request. Immediately inspect the response and enter `$LASTEXITCODE` before issuing the next request; zero and the expected response are both required. An error or unexpected output is a stop, not an invitation to guess. Confirm both monkeys are disabled, the expected watchers are visible, and shard 1's assault flags are all false. If not, stop and determine why rather than altering an unknown process.

```{.powershell .numberLines}
curl.exe '-fsS' '--max-time' '3' 'http://127.0.0.1:8082/actuator/chaosmonkey/status'
curl.exe '-fsS' '--max-time' '3' 'http://127.0.0.1:8082/actuator/chaosmonkey/assaults'
curl.exe '-fsS' '--max-time' '3' 'http://127.0.0.1:8082/actuator/chaosmonkey/watchers'
curl.exe '-fsS' '--max-time' '3' 'http://127.0.0.1:8081/actuator/chaosmonkey/status'
```

Run the following pair three times, recording each response, elapsed seconds, exit code, and time. The five-second RPC limit bounds a probe; it is not the dashboard's deadline. A successful response should include the seeded `demo-2` or `demo-0` respectively and the corresponding `servedByPod`; confirm actual output. Before proceeding, require all six calls to succeed in under one second. Check server metrics on ports `8081` and `8082` and client metrics on `8085` at `/actuator/prometheus`, recording the relevant series and timestamps; absence of a particular series is also evidence to report.

```{.powershell .numberLines}
$rpc = 'com.workshop.grpc.inventory.InventoryService/ListProducts'
$argsForList = @('-plaintext', '-import-path', '.\proto\src\main\proto', '-proto', 'inventory.proto', '-max-time', '5', '-d', '@')
$t = [System.Diagnostics.Stopwatch]::StartNew()
'{}' | grpcurl @argsForList '127.0.0.1:19091' $rpc
$code = $LASTEXITCODE; $t.Stop(); "shard 0: exit=$code seconds=$($t.Elapsed.TotalSeconds) at=$(Get-Date -Format o)"
$t = [System.Diagnostics.Stopwatch]::StartNew()
'{}' | grpcurl @argsForList '127.0.0.1:19092' $rpc
$code = $LASTEXITCODE; $t.Stop(); "shard 1: exit=$code seconds=$($t.Elapsed.TotalSeconds) at=$(Get-Date -Format o)"
```

The elapsed value includes the `grpcurl` process and network overhead. Consistent baseline measurements on the same host help interpretation but do not subtract that overhead. Do not infer the owning shard from a client's dashboard selection; the direct port and returned record identify this comparison.

**Predeclare stop conditions.** One person watches the clock and controls restoration. Limit each injection window to **30 seconds**, starting immediately before sending the assault update, not when its response arrives. Immediately restore if shard 0 has any failed call or a call taking at least two seconds, an unexpected process or workload is affected, any assault other than the intended one is active, an Actuator control or required observation fails, or the 30 seconds expire. A five-second probe timeout is a failure, not a successful sample. If a probe is still running at the deadline, use another terminal to issue restoration immediately. These conservative thresholds are local exercise choices, not production objectives.

**Latency intervention.** On shard 1 only, first explicitly clear all assault kinds while disabled; check the HTTP response, then GET `/assaults` and verify all five flags are false before proceeding. Enable the monkey, check `/status`, and only then set latency. Check each command's exit code and response; stop on a failure. A failed or timed-out update may nevertheless have taken effect: immediately use the restoration sequence below, and if it cannot be confirmed, stop your shard 1 process. Do not enable shard 0.

```{.powershell .numberLines}
@'
{
  "latencyActive": false, "exceptionsActive": false,
  "killApplicationActive": false, "memoryActive": false, "cpuActive": false
}
'@ | curl.exe '-fsS' '--max-time' '3' '-X' 'POST' `
  '-H' 'Content-Type: application/json' '--data-binary' '@-' `
  'http://127.0.0.1:8082/actuator/chaosmonkey/assaults'
curl.exe '-fsS' '--max-time' '3' 'http://127.0.0.1:8082/actuator/chaosmonkey/assaults'
curl.exe '-fsS' '--max-time' '3' '-X' 'POST' 'http://127.0.0.1:8082/actuator/chaosmonkey/enable'
curl.exe '-fsS' '--max-time' '3' 'http://127.0.0.1:8082/actuator/chaosmonkey/status'
```

```{.powershell .numberLines}
@'
{
  "level": 1, "latencyRangeStart": 1000, "latencyRangeEnd": 2000,
  "latencyActive": true, "exceptionsActive": false,
  "killApplicationActive": false, "memoryActive": false, "cpuActive": false
}
'@ | curl.exe '-fsS' '--max-time' '3' '-X' 'POST' `
  '-H' 'Content-Type: application/json' '--data-binary' '@-' `
  'http://127.0.0.1:8082/actuator/chaosmonkey/assaults'
curl.exe '-fsS' '--max-time' '3' 'http://127.0.0.1:8082/actuator/chaosmonkey/assaults'
```

Confirm only latency is active and the range and level match. Repeat the direct probe pair up to three times within the window, stopping sooner on any stop condition. Capture metrics and relevant client/server log lines as time permits. The hypothesis is supported **only for this small sample** if all three affected calls succeed and take at least one second while all three comparison calls succeed in under one second. A slower control, unsuccessful affected call, or insufficient samples means the specified hypothesis was not demonstrated; retain the data rather than manufacturing a pass. A missing delay may indicate that the call did not cross the expected proxy, configuration was ineffective, or another assumption was wrong.

**Restore immediately.** Disable the monkey first, then clear every assault and inspect both status and configuration. This order favors stopping injection before changing settings. Use a second terminal if the first is blocked; do not wait for a stuck probe.

```{.powershell .numberLines}
curl.exe '-fsS' '--max-time' '3' '-X' 'POST' 'http://127.0.0.1:8082/actuator/chaosmonkey/disable'
@'
{
  "latencyActive": false, "exceptionsActive": false,
  "killApplicationActive": false, "memoryActive": false, "cpuActive": false
}
'@ | curl.exe '-fsS' '--max-time' '3' '-X' 'POST' `
  '-H' 'Content-Type: application/json' '--data-binary' '@-' `
  'http://127.0.0.1:8082/actuator/chaosmonkey/assaults'
curl.exe '-fsS' '--max-time' '3' 'http://127.0.0.1:8082/actuator/chaosmonkey/status'
curl.exe '-fsS' '--max-time' '3' 'http://127.0.0.1:8082/actuator/chaosmonkey/assaults'
```

Confirm disabled status and all five flags false. Allow in-flight work to finish, then repeat the same three probe pairs and metric snapshots. If the original baseline does not return, record that and investigate; do not assert recovery from a successful disable response alone. If control is unreachable or the configuration cannot be verified, stop **your** shard 1 process with `Ctrl+C`, keep other people away from it, and report restoration as unverified. Restart only after diagnosing, with the original disabled configuration; the default in-memory shard loses its data on restart and must be reseeded before comparable probes.

**Separate exception experiment.** Only after latency is restored and the original baseline is re-established, optionally test a new hypothesis: three shard 1 list calls will report failure while three shard 0 calls succeed in under one second. Re-enable shard 1 as above while all flags are false, confirm status, then send the following update and inspect `/assaults`. The same 30-second limit and stop conditions apply; the injected exception's observed status and description are data, not a predetermined answer.

```{.powershell .numberLines}
@'
{
  "level": 1, "latencyActive": false, "exceptionsActive": true,
  "killApplicationActive": false, "memoryActive": false, "cpuActive": false
}
'@ | curl.exe '-fsS' '--max-time' '3' '-X' 'POST' `
  '-H' 'Content-Type: application/json' '--data-binary' '@-' `
  'http://127.0.0.1:8082/actuator/chaosmonkey/assaults'
curl.exe '-fsS' '--max-time' '3' 'http://127.0.0.1:8082/actuator/chaosmonkey/assaults'
```

Repeat up to three probe pairs and capture errors, exit codes, timing, logs, and metrics. Then use the same disable-and-clear sequence immediately and verify the baseline again. Never run latency and exception injections together for this comparison. A probe that times out or cannot reach the server is a failed observation, but it is not by itself proof that the injected exception reached the client. This recipe does not promise `UNAVAILABLE`, `ABORTED`, a retry, a reconnect, or failover; an exception thrown by advice can occur outside normal application mapping.

Finally stop only the client, the three inventory servers, and the registry that you started, in that order, using `Ctrl+C` in their respective terminals. Confirm their processes and listeners have ended without terminating unrelated processes. The workshop uses in-memory inventory by default, so its demonstration data disappears; no cleanup of other people's files, containers, or processes is authorized. The workshop's container smoke script tests a different recovery path and is not a substitute for this fault-injection procedure.

### Optional Container Investigation

After completing Chapter 14, you can design an isolated container version of the same experiment: use a private network, publish the control endpoint only on host loopback, retain separate target and comparison servers, and apply the same baseline, stop, and restoration checks. First inspect how the workshop's `scripts/container-smoke.ps1` creates uniquely named resources and cleans up only its own containers, network, and volume. That script does not perform this injection experiment, and the local-process commands above cannot simply be assumed to target the right container. A containerized chaos recipe and its cleanup need their own live verification; until then treat this as a design exercise, not a tested run command. Do not expose the unauthenticated control endpoint to a shared network.

### Interpret the Result With Care

Suppose the affected samples are slower and the comparison samples remain fast. That supports the specific prediction under this configuration, workload, and observation window; it does not establish that production traffic, every RPC type, a different number of shards, or an entire failure class would behave the same way. Suppose both shards slow down. The common machine, CPU scheduling, another workload, or the measurement tool might be involved; the comparison has exposed a confounder, not proven its cause. Suppose the targeted calls fail with an unexpected code. Record the code and logs, locate the boundary where it arose, and make any stronger claim only after an appropriate test.

An exception, delay, process termination, network partition, and data loss are different interventions. Neither a latency injection nor an exception injection tests the others. In particular, these shards hold separate local in-memory data, not replicas of one another. A healthy shard 0 cannot establish continuity of shard 1's data. Repeated polling is also not proof of an automatic retry of the same RPC, and a later successful read is not proof that a mutation was applied exactly once. If a result motivates a new requirement, write it as a specific contract and add controlled tests without replacing the evidence from the running system.

### Common Pitfalls & Rapid Diagnosis

| Symptom or assumption | First diagnostic step |
| :--- | :--- |
| A latency-only update has an unexpected effect | In Chaos Monkey `4.0.0`, `/assaults` updates are partial: omitted flags can remain active. Stop and restore, then inspect the full configuration rather than trusting the submitted payload. |
| `level: 1` is mistaken for a network partition | Check the watcher, proxy boundary, and eligible invocation. This level selects every eligible invocation for the configured request assault; it does not partition the network. |
| An injected exception is assumed to follow application gRPC status mapping | Correlate the actual client status with server logs and the proxy and application boundaries; advice can throw before normal application mapping. |
| `grpcurl` wall time is treated as pure server latency | Compare the same baseline and intervention measurements and server-side timing boundaries; process startup and network overhead are included in wall time. |
| A quiet dashboard is taken as proof of health | Check polling, stream state, timestamps, direct probes, and relevant metrics. Unchanged or stale content can appear quiet even when observation has stopped. |

> **Verification note.** Injection remains disabled by default. Run only on an owned, disposable local host or isolated VM after verifying the firewall and all listener boundaries; loopback advertising alone does not secure the gRPC listener. If control or observation is lost, stop and follow the restoration procedure above.

> **Where to Go Next.** Develop game-day runbooks with explicit ownership, stop conditions, and restoration; study distributed tracing and sampling so missing spans are not mistaken for missing calls. Consider bounded fault-injection CI gates in isolated environments, and turn confirmed incident lessons into deterministic post-incident regression tests where practical.

### Recap

- Start with a measurable baseline, falsifiable hypothesis, isolated comparison, one intervention, stop conditions, and restoration.
- The workshop's endpoint updates are partial; inspect and clear other assault types before enabling one on a single owned shard.
- Direct probes, metrics, and the dashboard measure different boundaries. Old dashboard content is not a freshness signal.
- A local observation is limited evidence, not proof of a particular gRPC status, retry, replicated storage, or failover.

### Further Reading & References

- [Pinned workshop README: Quick Start and Chaos Monkey recipes](https://github.com/jimcakalic/grpc-inventory-workshop/blob/19ad164f0c0abd20fa2ef8ae2f99d3d083a97120/README.md#chaos-monkey-demo-recipes); its `inventory-server/src/main/resources/application.yml`, `InventoryGrpcService`, `InventorySnapshotPollingLifecycle`, `InventorySnapshotFeed`, and `InventoryRpcMetrics` describe the local implementation.
- Chaos Monkey for Spring Boot `v4.0.0`: [endpoint implementation](https://github.com/codecentric/chaos-monkey-spring-boot/blob/v4.0.0/chaos-monkey-spring-boot/src/main/java/de/codecentric/spring/boot/chaos/monkey/endpoints/ChaosMonkeyRestEndpoint.java), [partial-update DTO](https://github.com/codecentric/chaos-monkey-spring-boot/blob/v4.0.0/chaos-monkey-spring-boot/src/main/java/de/codecentric/spring/boot/chaos/monkey/endpoints/dto/AssaultPropertiesUpdate.java), [defaults](https://github.com/codecentric/chaos-monkey-spring-boot/blob/v4.0.0/chaos-monkey-spring-boot/src/main/java/de/codecentric/spring/boot/chaos/monkey/configuration/AssaultProperties.java), and [assault documentation](https://github.com/codecentric/chaos-monkey-spring-boot/blob/v4.0.0/chaos-monkey-docs/src/main/asciidoc/assaults.adoc).
- Workshop `InventoryGrpcServiceTest` exercises in-process inventory RPCs and exact application statuses; it is not a live Chaos Monkey endpoint test. The workshop's [transport telemetry description](https://github.com/jimcakalic/grpc-inventory-workshop/blob/19ad164f0c0abd20fa2ef8ae2f99d3d083a97120/README.md#transport-telemetry) explains metric boundaries.
- [Principles of Chaos Engineering](https://principlesofchaos.org/) discusses hypotheses, steady state, and limiting blast radius. Apply the more restrictive local-only safety rules in this chapter to the exercise.
:::

## Check Your Intuition

1. Why is a passing deterministic in-process test not equivalent to observing the running local processes during a controlled disturbance?
2. The dashboard displays an old shard 1 record and no new events. Can you conclude that polling is healthy or that the shard is unavailable? What additional observations help?
3. If both direct shard probes become slow during the shard 1 experiment, what does the comparison tell you, and what does it not tell you?
4. Why must the operator inspect and clear exception, process-termination, memory, and CPU settings before enabling a latency-only experiment?
5. After an injected exception, what evidence would be needed before claiming a particular gRPC status, a retry, or failover?
6. Which evidence would you seek first for an incorrect status mapping, a TLS hostname mismatch, and a suspected retry during a shard delay? What complementary check and safety limits apply?

## Cleanroom Brief

Design an experiment for the published starter's lookup boundary without assuming it already has a running server or chaos endpoint. Describe a disposable test environment you would first build or obtain, its workload, measurable baseline, single intervention, comparison, stop conditions, restoration, and evidence. Keep the existing Chapter 1 contract tests unchanged. Label any proposed implementation as new work, not a feature of the published starter.

## Applied Exercise: An Evidence Ledger

Write a falsifiable prediction and a table with baseline, intervention, and recovery rows. Include timestamps, target and control, sample counts, observed durations and exit codes, a stop threshold, and the actual cleanup outcome. If the local workshop prerequisites and isolation are available, optionally follow the worked scenario; otherwise fill in the planned measurements and explicitly mark every live observation **not run**. Explain one plausible result that would refute your prediction and one that would leave it inconclusive.

## Verification Gate

Report the exact repository and revision, safety checks, build result, each experiment's configuration and observation window, raw probe and metric evidence, stop condition or normal end, and post-restoration observations separately. Mark unavailable checks and unexecuted commands **not run**. Explain the limits of the sample and measurement boundaries; do not convert an endpoint response, a static dashboard, or a plan into a claimed successful resilience test.