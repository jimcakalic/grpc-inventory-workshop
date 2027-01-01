# Chapter 14: From a Local Process to a Container

*A deployment-oriented extension to the Suiren exercises*

::: lecture
## Learning Objectives

After this chapter, you should be able to distinguish an image from a running container, trace the starter's browser and gRPC connections across their network boundaries, build and inspect the supplied local scaffold without mistaking packaging for testing, and explain what Kubernetes adds—and does not add—to a single-host demonstration.

## Lecture Notes: Package the Example Without Inventing a Deployment

Running a Java application directly is the shortest path from source to feedback: your operating system starts a JVM, and you manage its Java version, dependencies, configuration, ports, logs, and shutdown. A container packages an application and its runtime into an **image**, then runs an isolated **container** created from that image. Containers still use a host's kernel and resources; they are not independent physical machines. On Windows, Podman normally runs Linux containers inside a Linux virtual machine, adding another boundary between Windows and the container.

An image is a reusable, read-only template, not a running service. A container is an instance with a process and its own writable layer and network context. Starting two containers from one image gives two instances, not one shared JVM. Removing a container does not remove its image; without a separately managed volume, do not rely on the container's writable layer surviving removal. A tag such as `suiren-starter:local` is a convenient local name, not a guarantee of immutable contents or remote availability.

> **Where to Go Next — Containers.** Explore [Linux namespaces](https://man7.org/linux/man-pages/man7/namespaces.7.html) and [seccomp](https://docs.kernel.org/userspace-api/seccomp_filter.html) to understand isolation and syscall filtering; neither makes an untrusted workload automatically safe.

### Image Layers and Cache Boundaries

Image builds can reuse cached layers when their instructions and inputs have not changed. Order `COPY` instructions so that stable dependency descriptors come before frequently edited source where the build recipe permits, then resolve dependencies before copying the source: a source edit can otherwise invalidate that layer and later work. Cache behavior depends on the builder and inputs; verify a changed dependency really invalidates the appropriate step. Multi-stage builds can leave build tools behind, but do not automatically remove secrets or vulnerabilities.

Tags, including `:latest`, can be moved to different content. A digest identifies specific image content; record and verify the digest and its provenance when reproducibility matters. A non-root runtime user reduces privileges inside the container, but still needs access to its files and is not a substitute for host and cluster security controls.

> **Where to Go Next — Images.** Learn how an [SBOM](https://www.cisa.gov/sbom) records components and how image signing and verification establish an intended publisher and artifact integrity. Neither alone proves an image is free of vulnerabilities.

### Podman: Rootless and Daemonless

Podman can run containers rootlessly under an ordinary user's account using user namespaces and mapped IDs. Its daemonless model starts processes without requiring a persistent central engine daemon; it does not mean containers lack processes, a host kernel, or security responsibilities. On Windows the Linux VM remains a separate boundary, and host file permissions and networking can differ from native Linux.

> **Where to Go Next — Podman.** Explore [Quadlet and systemd](https://docs.podman.io/en/latest/markdown/podman-systemd.unit.5.html) for managed services. Before relying on `podman generate kube`, check the installed version's documentation for deprecation and supported alternatives.

### Worked Reasoning: From Source to a Running Process

Consider two edits to a Java application: one changes only a method body, while the other changes the dependency descriptor. A layered recipe that copies dependency descriptors and resolves dependencies before copying the source may reuse the dependency layer for the first edit. The second edit should invalidate the descriptor's layer and the steps that depend on it. This is a strategy, not a promise that every dependency will be downloaded only once: build arguments, base image changes, cache configuration, and networked dependency resolution can affect the outcome. Read the actual recipe and build output before attributing a fast build to cache reuse.

The build context is also a boundary. A broad context can send files the build does not need, potentially including local credentials or generated output. An ignore file reduces that exposure, but it does not excuse inspecting the context or treating a builder as trusted without review. A file copied into a layer can remain in an earlier layer even if a later command removes it. Keep credentials out of the context and image layers, and use the builder's documented secret mechanism when a build legitimately requires one.

After the build, distinguish the image's configured user from the identity that owns a mounted host directory. The image may set a numeric user that can read the application JAR but cannot write a volume. In rootless Podman, user-namespace mapping translates container IDs to host IDs; the same number inside the container need not denote the same host identity. Check the actual mapping and the directory's owner and permissions before changing either. An SELinux denial is a separate access-control decision, so ordinary Unix permissions alone do not rule it out.

The image digest identifies content, whereas a tag provides a movable reference to content. A team can record both a readable tag and the resolved digest, then compare what the deployment actually pulled with what was reviewed. A digest is not a vulnerability assessment or a signature: trusted sourcing and signature verification answer different questions. Multi-architecture images can also involve an index and platform-specific manifests, so compare the appropriate resolved identifiers for the node's architecture.

### Memory and Process Shutdown Are Separate Budgets

A JVM heap is the region used for Java objects, not a measurement of every byte charged to a container. Metaspace, compiled code, native libraries, direct buffers, thread stacks, and other process or cgroup memory contribute to the total. The exact accounting depends on the operating system and cgroup configuration. A container limit that leaves no room beyond the heap can be exceeded even when the Java heap itself has not thrown an exception. Conversely, an `OutOfMemoryError` can arise from a JVM allocation limit without the container being killed. These are different failure observations.

Start diagnosis with the container's termination state and events, then correlate timestamps with memory usage and application logs. `OOMKilled` is useful evidence of an out-of-memory termination; a bare exit code or `SIGKILL` is not enough to prove why it happened. Check which process was killed and whether the node itself experienced pressure. Review the JVM's effective flags and container awareness for the deployed Java version, not just the intended configuration. Choose a heap budget with measured non-heap headroom, test realistic load, and monitor the resulting limit and usage; increasing a limit without understanding the workload can merely postpone the failure.

![JVM memory components share a container cgroup memory limit.](../figures/jvm-memory-vs-cgroup-limit.svg)

Shutdown has its own time budget. When a runtime requests a stop, signal delivery first depends on the actual process tree. If Java is the container's entrypoint process, it can receive the stop signal directly; if a shell is PID 1, the shell must forward the signal or replace itself with the JVM. Do not assume every shell wrapper forwards signals. An init process may provide forwarding and child reaping, but its behavior and configuration still need verification.

Once the JVM receives a graceful termination request, the application needs enough time to stop admitting work and execute its lifecycle callbacks. For a service using `SmartLifecycle`, inspect the actual implementation and observe readiness, active work, and completion rather than assuming signal receipt proves a successful drain. A container runtime or orchestrator can send a forced kill after its grace period; that later signal cannot be handled by the application. Align the application drain timeout with the orchestrator's budget, including any pre-stop work, and exercise an owned instance with a controlled in-flight request. Record completed, rejected, interrupted, and uncertain requests separately.

![Signal delivery from the container runtime to the JVM during shutdown.](../figures/pid1-sigterm-shutdown.svg)

### Which Starter Do You Actually Have?

The original **published** starter pinned at `2463dac9d5e397547709e31cae6c1010d1f1b670` contains the intentionally unfinished unary lookup exercise. It has **no application runtime or `Containerfile`**. A fresh clone of that revision cannot perform the container walkthrough below as written, even after the Chapter 1 adapter is completed.

The walkthrough describes a **local, unpublished working-tree scaffold** based on that revision. Use it only if you have been given that working tree or a corresponding archive containing its runtime, web application, build configuration, and `Containerfile`. Confirm the supplied files and ask your instructor if they are missing; do not copy the workshop's different `Containerfile` into the starter or assume that a clean checkout contains them. Learner changes to the adapter can change the observed lookup result, so record your own working-tree state as well as the base revision.

This scaffold runs an example web application and a small read-only gRPC server in the **same container**. The server has fixed demonstration data: `SKU-42` has seven units, and other SKUs are not found. The web form calls the learner's `GrpcInventoryClient`; the supplied scaffold still leaves that adapter unfinished. Submitting a valid SKU therefore displays a pending-exercise message, even though the example server itself can answer a direct gRPC call. After a correct Chapter 1 implementation, rebuilding the image can instead show the found or not-found result. Neither outcome by itself establishes that the contract tests or quality gates passed.

### Distilled Mechanics: Follow the Boundaries

1. The `Containerfile` first uses Maven `3.9.16` on Java 21 to package the application. Its second stage copies the resulting JAR into a Java 21 JRE image and runs it as user `10001`. The build stage and its toolchain are not the runtime stage.
2. `-DskipTests` compiles test sources but does **not** execute the tests. A successful image build establishes packaging completed for that build; it does not establish a passing test suite, PMD check, or coverage gate. Run normal Maven verification separately against the working copy and report its actual result.
3. The web application listens on container port `8080`. `-p 8080:8080` requests forwarding from host port `8080` to that container port. The `EXPOSE 8080` declaration documents the intended port; it does not publish the port by itself.
4. The example gRPC server and client channel use `127.0.0.1:9091` **inside** the container. That loopback address belongs to the container's network context, not the Windows host. The server is not published by the shown command; even adding a port mapping would not make a listener bound only to container loopback reachable via the container's external interface. Changing the server binding is a separate security decision, not a prerequisite for this web exercise.

The browser-to-application path is therefore: browser on the host → published host web port `8080` → container web port `8080` → local client adapter → container loopback gRPC server `127.0.0.1:9091`. In the unfinished scaffold, the adapter stops at its exercise placeholder before making the lookup RPC. The fixed server's existence does not make the browser lookup complete.

![Figure 14.1: The preview container's published web port and internal loopback gRPC path.](../figures/ch14-container-boundary.svg)

### Worked Steps: Build, Observe, and Stop

**Before you start:** obtain the unpublished scaffold and work from its starter root, not the workshop root. Install Podman and allow enough disk space and network access to download the base images and Maven dependencies. On Windows, Podman needs a configured, running Linux Podman machine and a working connection; see the Podman machine documentation below. Use `podman machine list` and `podman info` to inspect the setup. If no machine exists, follow the installation instructions and create one only when authorized; do not initialize, stop, or remove someone else's machine. Leave a shared machine running when finished.

Choose a trusted development host and check that host port `8080` is free. Check `podman ps -a` and `podman images` first: do not take over an existing container named `suiren-starter` or overwrite someone else's `suiren-starter:local` tag. If there is a conflict, coordinate with its owner or choose a unique container name, image tag, and free host port consistently in all the commands below. Never stop an unknown process merely to free a port.

1. From the supplied starter root, build the image:

   ```{.powershell .numberLines}
   podman build -t suiren-starter:local -f Containerfile .
   ```

   The final `.` is the build context: the directory whose files can be sent to the build. The scaffold's `.containerignore` excludes, among other things, `target`, so the JAR is built in the build stage rather than copied from an old local Maven output. If dependencies cannot be downloaded or compilation fails, report that failure rather than treating an image tag as proof of success.

2. Start the image in the foreground:

   ```{.powershell .numberLines}
   podman run --rm --name suiren-starter -p 8080:8080 suiren-starter:local
   ```

   `--name` identifies this instance; `--rm` removes its container after it stops. The command displays application logs in this terminal. Wait for startup, then open <http://localhost:8080/> on the host. Submit `SKU-42`. With the supplied unfinished adapter, expect the pending-exercise message; with your completed adapter, the expected demonstration result is seven units. Try a different SKU to explore the not-found path only after implementing the adapter. A web page loading proves the web path responded, not that the lookup or tests passed.

3. While it is still running, open a second terminal and inspect **your** container:

   ```{.powershell .numberLines}
   podman ps --filter name=suiren-starter
   podman port suiren-starter
   podman logs suiren-starter
   ```

   Confirm the container name and image in the listing before using the name in later commands. The port listing should show the published web mapping, not a published gRPC port. If startup or the browser request fails, inspect the logs, machine connection, image build output, and port ownership; do not infer a successful run. On Windows, host-to-machine forwarding depends on the Podman machine configuration.

4. In the foreground terminal, press `Ctrl+C` to stop **your** container. Alternatively, after confirming ownership and the exact name, use `podman stop suiren-starter` in the second terminal. The `--rm` option removes that stopped container, so collect its logs before stopping it; the image remains. If you created the image tag for this exercise and no one else needs it, optionally remove just that tag with `podman rmi suiren-starter:local`. Do not use global prune commands or remove a shared machine, image, volume, or another person's container.

The displayed run command does not specify a host address: publishing may make the web port reachable beyond localhost, depending on Podman, its virtual machine, firewall, and network configuration. It is not authentication. For a loopback-only intent, one can replace `-p 8080:8080` with `-p 127.0.0.1:8080:8080`; verify the effective Windows/Podman-machine forwarding and firewall behavior for your setup rather than assuming isolation. Use a trusted host and network, and do not expose this teaching scaffold to untrusted clients. The starter's gRPC path is plaintext; TLS and mutual TLS (mTLS) are **not** part of this scaffold.

### Beyond One Container: Kubernetes Concepts

Direct processes are simple for local debugging, but the operator assembles and supervises their environment. A container makes the runtime bundle and startup command more repeatable, but a single container on one host still depends on that host. Kubernetes is an orchestration system: it accepts desired workload descriptions and controllers work toward them across a cluster. It does not automatically make application state durable, configure secure transport, or prove that operations are safe to retry.

Podman builds and runs containers; Kubernetes coordinates workloads, so using one does not rule out using the other. Images built by Podman still need to be compatible with and available to the cluster's nodes. For one local teaching process, a supervised Java application may be simpler; for a small single-host deployment, a container engine and multi-container tooling may suffice. A managed application platform or Kubernetes may help a team operate multiple workloads and rollouts, but adds platform constraints or responsibilities for configuration, networking, access, upgrades, and observation. Compare those costs against the actual availability and staffing requirements instead of adopting orchestration solely because it is available.

| Concept | Responsibility and limit |
| :--- | :--- |
| **Pod** | The smallest deployable unit: one or more co-located containers share a network context and can share volumes. A Pod can be replaced; its identity and local writable state are not a durability guarantee. |
| **Deployment** | A controller manages replaceable Pod replicas and rollouts toward a desired state, often for stateless services. Replicas alone do not synchronize application state. |
| **StatefulSet** | A controller gives Pods stable ordinal identities and can associate persistent storage with them. Identity or a volume alone does not provide replication, fencing, or safe failover. |
| **Service** | A stable networking abstraction for reaching selected Pods despite changing Pod addresses. A headless Service can expose individual endpoints; a Service is not encryption or an application-level discovery policy. |
| **Probes** | Startup probes allow initialization time, readiness controls eligibility for ordinary Service traffic, and liveness can trigger a restart after repeated failures. An HTTP response or a passing probe proves only what its check actually measures. |

![Startup, readiness, and liveness probes across a container lifecycle.](../figures/k8s-probes-lifecycle-timeline.svg)

> **Where to Go Next — Kubernetes.** Study [StatefulSets and persistent volumes](https://kubernetes.io/docs/concepts/storage/persistent-volumes/), [CNI networking](https://kubernetes.io/docs/concepts/extend-kubernetes/compute-storage-net/network-plugins/), [Ingress](https://kubernetes.io/docs/concepts/services-networking/ingress/), and [RBAC](https://kubernetes.io/docs/reference/access-authn-authz/rbac/). Storage, network exposure, and least-privilege access each require explicit design.

### Worked Reasoning: Traffic and Probe Boundaries

Suppose a client in one Pod calls `localhost`. That name refers to the client's own Pod network namespace; containers in that Pod share it, but a separate Pod has its own network context. A Service name instead resolves to a Service address or, for a headless Service, to endpoint addresses according to the cluster's DNS configuration. The Service's port and its target port need not be the same number. Verify the destination, protocol, and listener binding at each boundary before concluding that the application is unreachable.

A Service selector matches Pod labels, not a Deployment's name. If the labels do not match, the Service can exist without useful endpoints. Read the Service selector, Pod labels, and EndpointSlices together, and consider readiness conditions as well as ports. A matching endpoint does not prove that the server listens on the right interface, that a network policy allows traffic, or that TLS names match. Conversely, directly reaching a Pod does not prove the Service selects it. These observations isolate different segments of the path.

Probes answer different operational questions. A startup probe gives an application time to initialize; until it succeeds, Kubernetes suppresses liveness and readiness probing for that container. Once startup succeeds, readiness controls whether the Pod normally receives Service traffic. Readiness can change again later, and a failure alone does not restart the container. A liveness probe detects a condition for which restarting that container is intended; repeated failures can cause a restart. Without a startup probe, liveness timing must itself accommodate startup. These distinctions depend on the configured probes, thresholds, and Kubernetes behavior, not on the names of arbitrary application endpoints.

Avoid putting a transient external dependency into liveness without considering the consequence: many otherwise healthy replicas could restart together during a dependency outage. Whether readiness should depend on that dependency is also a design decision; removing every replica from traffic can change the failure mode. Probe success is not a substitute for checking a real request and its contract. Compare probe events, endpoint readiness, restart counts, and application logs before changing thresholds, and test slow initialization as well as a genuinely stuck process.

Configuration has a lifecycle too. Environment variables are supplied to a process when it starts; changing a ConfigMap or Secret does not rewrite the environment of an already running process. Mounted configuration has different update behavior and the application may still need to reread it. Check the delivery mechanism, the deployed Pod specification, and the application's documented reload support. If a rollout is needed, use the authorized workload procedure and verify the replacement actually receives the intended values. Never expose secret values in shared diagnostic output merely to prove a configuration changed.

### A Diagnostic Sequence That Preserves Evidence

When a deployment fails, first identify the exact workload, namespace, container, and observation time. A restart can replace a process before its logs are collected, and a new Pod can have a different address even when a controller preserves the workload name. Compare current and previous container termination information where available. Record whether the failure occurred during startup, after readiness, or during termination; those timelines point to different hypotheses. Inspect events and logs before changing settings, and avoid restarting a shared workload just to see whether it recovers.

Next follow one request from its origin. Identify the caller's network context, the name or address it used, the destination port, the Service selector and endpoint if applicable, and the server's actual listener. A DNS response, an open port, and a successful application response are different pieces of evidence. If TLS is involved, verify the expected peer name and trust separately from network reachability. If the Service has no ready endpoint, investigate labels and readiness before changing the client. If a direct Pod request works but the Service does not, that narrows the search without establishing why the selection or routing failed.

Change one justified setting at a time in an authorized environment and repeat the same observation. Save relevant timestamps and the effective configuration without recording secrets. Report a timeout, a refused connection, a probe failure, or a forced termination as the observation it is, not as proof of a preferred explanation. A corrected example remains evidence for that particular environment and workload; it does not establish that other nodes, images, traffic levels, or failure conditions behave identically.

The separate `grpc-inventory-workshop` reference at pinned revision `19ad164f0c0abd20fa2ef8ae2f99d3d083a97120` has its own `Containerfile`, `k8s/` manifests, and container smoke scripts. Its `com.workshop.*` reactor is not the single-module `org.suiren` scaffold. For example, its inventory server manifest uses a StatefulSet and a headless Service; its probes and lifecycle checks belong to that workshop implementation, not to the starter.

A local Podman image tag is not automatically visible to Kubernetes nodes: they may have a different image store, a different virtual machine, or be on other hosts. Nodes must be able to obtain the intended image by an appropriate registry or cluster-specific loading mechanism, with correct pull policy and credentials where required. The workshop uses its own image names. Consult the pinned [workshop README](https://github.com/jimcakalic/grpc-inventory-workshop/blob/19ad164f0c0abd20fa2ef8ae2f99d3d083a97120/README.md) for deployment details, image availability, prerequisites, and the optional TLS/mTLS secure profile; its default local examples are not a production security configuration. Before applying anything, independently confirm the cluster context, namespace, permissions, and ownership with your instructor. Do not deploy to or delete resources from an unverified or shared cluster.

A smoke drill checks selected end-to-end paths in a particular environment; it complements rather than replaces unit, contract, integration, and quality-gate tests. Even a successful local smoke drill does not demonstrate multi-host failover, replicated storage, production security, or correctness under every failure. This chapter does not claim that any build, test, smoke drill, or cluster deployment has passed.

### Worked Workshop Deployment: An Isolated Kubernetes Namespace

This separate reference exercise uses the pinned **workshop**, not the Suiren starter. In this example, Kubernetes keeps one registry, three inventory shard Pods, and one dashboard client near their requested state. The registry Service gives the servers and client a stable name; the inventory headless Service exposes individual Pods. The registry's own watch-based discovery and the client's shard-aware routing still have work to do: Kubernetes does not replace those application contracts.

The commands below use PowerShell 7 from the pinned workshop root. You also need a **separately approved, disposable local cluster**, permission to create a namespace and its resources, working `kubectl` and Podman connections, and the optional tools in Technical Requirements. Nothing here creates a cluster or chooses one for you. If an approved target or permissions are unavailable, trace the manifests as a design exercise; do not use a shared or production cluster. Inspect the active configuration and stop if the context or cluster is not the one authorized for this drill:

```{.powershell .numberLines}
kubectl config get-contexts
kubectl config current-context
kubectl version --client
podman info
```

Choose the exact approved context explicitly below; do not change the global current context. Use Kubernetes 1.32 or newer and confirm the StatefulSet's `apps.kubernetes.io/pod-index` label is available: the manifest reads that label as the shard ID. The dashboard Service requests cluster-wide NodePort `30080`; check with the cluster operator that it is allowed and unallocated. A namespace does **not** isolate NodePort allocation or necessarily prevent network access. The demo exposes HTTP and Actuator endpoints without authentication, so use an isolated trusted cluster and verify its firewall and access controls before continuing.

```{.powershell .numberLines}
$ctx = 'REPLACE_WITH_APPROVED_CONTEXT'
kubectl --context=$ctx cluster-info
kubectl --context=$ctx get services --all-namespaces -o wide
```

Create your own uniquely named namespace only after confirming the context; if creation fails, **stop** rather than using an existing namespace. Keep `$ctx` and `$ns` in this PowerShell session for every command and check each exit code. The scripts and manifests use fixed resource names; applying them to an existing namespace could overwrite somebody else's work.

```{.powershell .numberLines}
$ns = 'suiren-demo-' + [guid]::NewGuid().ToString('N').Substring(0, 8)
kubectl --context=$ctx create namespace $ns
if ($LASTEXITCODE -ne 0) { throw 'Namespace creation failed; stop.' }
```

From the workshop root, build the three image names expected by the pinned manifests. Check your local image store first and do not overwrite another person's tags. The multi-stage `Containerfile` packages the reactor for each build and selects the corresponding application JAR; `-DskipTests` means these image builds are **not** Maven verification. Run the workshop's `mvn -B -fae clean verify` separately when testing its code.

```{.powershell .numberLines}
podman images
podman build --build-arg MODULE_NAME=registry -t localhost/grpc-inventory-registry:latest -f Containerfile .
if ($LASTEXITCODE -ne 0) { throw 'Registry image build failed.' }
podman build --build-arg MODULE_NAME=inventory-server -t localhost/grpc-inventory-server:latest -f Containerfile .
if ($LASTEXITCODE -ne 0) { throw 'Server image build failed.' }
podman build --build-arg MODULE_NAME=inventory-client -t localhost/grpc-inventory-client:latest -f Containerfile .
if ($LASTEXITCODE -ne 0) { throw 'Client image build failed.' }
```

Make those exact tags available to **every eligible cluster node** using your cluster's documented image-loading mechanism or an approved registry and matching manifest image names. The local Podman store may be in a different VM from the Kubernetes nodes. `IfNotPresent` can use an older cached image with the same mutable `latest` tag; verify what each node will run. This step is deliberately cluster-specific: a Podman build alone is not proof that Kubernetes can pull the image.

Apply the registry, server, and client manifests into your own namespace, waiting for each rollout. These checked-in manifests are **plaintext** and use in-memory inventory. They are suitable only for the isolated exercise. Stop and investigate any nonzero result rather than running subsequent steps.

```{.powershell .numberLines}
kubectl --context=$ctx --namespace=$ns apply -f .\k8s\01-registry.yaml
if ($LASTEXITCODE -ne 0) { throw 'Registry apply failed.' }
kubectl --context=$ctx --namespace=$ns rollout status deployment/grpc-registry --timeout=10m
if ($LASTEXITCODE -ne 0) { throw 'Registry rollout failed.' }
kubectl --context=$ctx --namespace=$ns apply -f .\k8s\02-servers.yaml
if ($LASTEXITCODE -ne 0) { throw 'Server apply failed.' }
kubectl --context=$ctx --namespace=$ns rollout status statefulset/inventory-server --timeout=15m
if ($LASTEXITCODE -ne 0) { throw 'Server rollout failed.' }
kubectl --context=$ctx --namespace=$ns apply -f .\k8s\03-client.yaml
if ($LASTEXITCODE -ne 0) { throw 'Client apply failed.' }
kubectl --context=$ctx --namespace=$ns rollout status deployment/inventory-client --timeout=10m
if ($LASTEXITCODE -ne 0) { throw 'Client rollout failed.' }
```

Inspect your resources and their events. Expect one registry Pod, three `inventory-server` Pods with distinct indices `0`, `1`, and `2`, and one client Pod; wait for all to report ready. Readiness is an application's declared readiness condition, not proof that a reservation is correct. Startup probes allow initialization; repeated liveness failures can restart a container. A failing readiness probe removes a Pod from ordinary Service traffic but does not itself restart it. For image-pull failures check node image availability; for pending or unready Pods inspect events, logs, network reachability, and the specific probe.

```{.powershell .numberLines}
kubectl --context=$ctx --namespace=$ns get pods -o wide --show-labels
kubectl --context=$ctx --namespace=$ns get endpointslices -l kubernetes.io/service-name=inventory-server
kubectl --context=$ctx --namespace=$ns describe pod inventory-server-0
kubectl --context=$ctx --namespace=$ns logs inventory-server-0 -c inventory-server
```

In a second terminal, set the same `$ctx` and `$ns` values, then forward only to the loopback interface. Keep this terminal open while you visit <http://127.0.0.1:18085/> and <http://127.0.0.1:18085/actuator/health/readiness>; stop forwarding with Ctrl+C. The dashboard may be empty because the default in-memory stores have no seeded products. A successful page and readiness response are not evidence of persistence or a successful mutation. NodePort reachability varies with the cluster's network and VM configuration; a loopback port-forward avoids assuming that `localhost:30080` works.

```{.powershell .numberLines}
kubectl --context=$ctx --namespace=$ns port-forward --address 127.0.0.1 service/inventory-client-ui 18085:8085
```

### Why TLS, and What mTLS Adds

Plaintext is convenient for a controlled local demonstration, but a network path is not private or trustworthy merely because the application uses gRPC. **Transport Layer Security (TLS)** authenticates the server and protects data in transit when trust and peer-name checks succeed. A certificate binds a public key to names such as `grpc-registry` or `inventory`; the client validates the certificate chain against a trusted certificate authority (CA) and verifies the name it intended to reach. A private key must remain secret. A CA trusted by the client is not itself proof that an arbitrary name is the intended peer.

With **mutual TLS**, the server also requests and verifies a client certificate. Client authentication establishes possession of a trusted identity; it does not automatically implement application authorization. This workshop's opt-in `tls` profile limits gRPC to TLS 1.3. Its listener setting determines whether a client certificate is required; the client-side mTLS setting requires a configured identity locally. A mismatch can prevent startup or connection. The inventory server acts in two roles: it accepts inventory calls and connects to the registry. The dashboard client connects to both registry and inventory. The custom inventory resolver uses the logical authority `inventory`, even when the discovered address is a Pod IP; its certificate therefore needs `DNS:inventory`. Registry clients connect to `grpc-registry`, which needs that DNS name in the registry certificate.

![Figure 14.2: Workshop gRPC connections and the peer names verified by their clients.](../figures/ch14-kubernetes-tls-boundaries.svg)

The following is a **disposable teaching configuration**, not a production certificate-management system. It uses one short-lived test CA and a shared test client identity, and Kubernetes Secrets whose access is controlled by the cluster's configuration. Kubernetes Secrets are not automatically encrypted at rest; cluster administrators and authorized workloads may access them. Use a private, isolated environment, protect the key directory, never commit it, and do not reuse these keys or identities elsewhere. Secure secret distribution, separate identities, authorization, rotation, revocation, and at-rest protection need their own production design. The profile protects **gRPC**, not the dashboard HTTP endpoint, Actuator, Kubernetes API, or HTTP probes.

An application can own its TLS configuration as this workshop does, or a separately configured proxy or service mesh can terminate TLS at a different boundary. The latter moves some certificate and operational responsibilities to the platform; it does not eliminate them or automatically protect the connection from that termination point to the application. For each hop, identify the authenticated peer, who manages issuance and rotation, how authorization is enforced, and which network paths remain unprotected. Validate the selected implementation rather than assuming a mesh supplies the same policy as this example.

### Prepare Disposable Certificates and Role-Specific Secrets

The book edition must supply `docs/suiren/examples/kubernetes-tls/` with the three patch files. Those files are part of the expanded book, **not** of the pinned workshop revision. Set `$bookRoot` to the root containing this book edition and keep the current directory at the separate pinned workshop root; the paths may coincide only if your checkout actually contains both the pinned workshop files and these book assets. Obtain the files from the instructor if they are absent.

```{.powershell .numberLines}
$bookRoot = 'REPLACE_WITH_BOOK_REPOSITORY_ROOT'
Test-Path "$bookRoot\docs\suiren\examples\kubernetes-tls\registry-patch.yaml"
Test-Path "$bookRoot\docs\suiren\examples\kubernetes-tls\server-patch.yaml"
Test-Path "$bookRoot\docs\suiren\examples\kubernetes-tls\client-patch.yaml"
openssl version
```

All three paths must exist. The following PowerShell example uses OpenSSL 3's `-copy_extensions` support and creates a uniquely named directory **under the workshop root**. Create the directory first:

```{.powershell .numberLines}
$d = Join-Path (Get-Location).Path ('suiren-tls-' + [guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $d -ErrorAction Stop | Out-Null
```

Before proceeding, restrict access to this directory to your account using your operating system's controls. The following commands create private keys, a test CA, and a separate untrusted CA for a negative check. The certificates expire after one day; a longer exercise needs new material and a controlled rollout. Stop if any command fails; use no production keys.

```{.powershell .numberLines}
function Invoke-DemoOpenSsl {
    & openssl @args
    if ($LASTEXITCODE -ne 0) { throw "OpenSSL failed: $LASTEXITCODE" }
}
Invoke-DemoOpenSsl req -x509 -newkey rsa:2048 -nodes -days 1 -keyout "$d/ca.key" -out "$d/ca.crt" -subj '/CN=Suiren Demo CA' -addext 'basicConstraints=critical,CA:TRUE' -addext 'keyUsage=critical,keyCertSign,cRLSign'
Invoke-DemoOpenSsl req -x509 -newkey rsa:2048 -nodes -days 1 -keyout "$d/other-ca.key" -out "$d/other-ca.crt" -subj '/CN=Other Demo CA' -addext 'basicConstraints=critical,CA:TRUE' -addext 'keyUsage=critical,keyCertSign,cRLSign'
Invoke-DemoOpenSsl req -new -newkey rsa:2048 -nodes -keyout "$d/registry.key" -out "$d/registry.csr" -subj '/CN=grpc-registry' -addext 'subjectAltName=DNS:grpc-registry' -addext 'extendedKeyUsage=serverAuth'
Invoke-DemoOpenSsl x509 -req -in "$d/registry.csr" -CA "$d/ca.crt" -CAkey "$d/ca.key" -CAserial "$d/ca.srl" -CAcreateserial -days 1 -copy_extensions copy -out "$d/registry.crt"
Invoke-DemoOpenSsl req -new -newkey rsa:2048 -nodes -keyout "$d/inventory.key" -out "$d/inventory.csr" -subj '/CN=inventory' -addext 'subjectAltName=DNS:inventory' -addext 'extendedKeyUsage=serverAuth'
Invoke-DemoOpenSsl x509 -req -in "$d/inventory.csr" -CA "$d/ca.crt" -CAkey "$d/ca.key" -CAserial "$d/ca.srl" -CAcreateserial -days 1 -copy_extensions copy -out "$d/inventory.crt"
Invoke-DemoOpenSsl req -new -newkey rsa:2048 -nodes -keyout "$d/client.key" -out "$d/client.csr" -subj '/CN=suiren-demo-client' -addext 'extendedKeyUsage=clientAuth'
Invoke-DemoOpenSsl x509 -req -in "$d/client.csr" -CA "$d/ca.crt" -CAkey "$d/ca.key" -CAserial "$d/ca.srl" -CAcreateserial -days 1 -copy_extensions copy -out "$d/client.crt"
Invoke-DemoOpenSsl verify -CAfile "$d/ca.crt" -purpose sslserver -verify_hostname grpc-registry "$d/registry.crt"
Invoke-DemoOpenSsl verify -CAfile "$d/ca.crt" -purpose sslserver -verify_hostname inventory "$d/inventory.crt"
Invoke-DemoOpenSsl verify -CAfile "$d/ca.crt" -purpose sslclient "$d/client.crt"
```

Create three Secrets in the namespace you just created. The registry receives only its own listener key; the shard receives its listener key and a client identity for registry calls; the dashboard client receives a client identity but no server private key. The CA's private signing key and the unrelated CA private key are never mounted. In this demo all three shards share an inventory listener identity; this is intentionally simplified and not a per-workload identity policy.

```{.powershell .numberLines}
kubectl --context=$ctx --namespace=$ns create secret generic suiren-registry-tls --from-file=ca.crt="$d/ca.crt" --from-file=registry.crt="$d/registry.crt" --from-file=registry.key="$d/registry.key"
if ($LASTEXITCODE -ne 0) { throw 'Registry Secret creation failed.' }
kubectl --context=$ctx --namespace=$ns create secret generic suiren-shard-tls --from-file=ca.crt="$d/ca.crt" --from-file=inventory.crt="$d/inventory.crt" --from-file=inventory.key="$d/inventory.key" --from-file=client.crt="$d/client.crt" --from-file=client.key="$d/client.key"
if ($LASTEXITCODE -ne 0) { throw 'Shard Secret creation failed.' }
kubectl --context=$ctx --namespace=$ns create secret generic suiren-client-tls --from-file=ca.crt="$d/ca.crt" --from-file=client.crt="$d/client.crt" --from-file=client.key="$d/client.key"
if ($LASTEXITCODE -ne 0) { throw 'Client Secret creation failed.' }
```

### Activate and Verify mTLS, Then Compare TLS

These strategic-merge patches add read-only Secret mounts and activate the workshop's secure profile; they leave the checked-in manifests unchanged. The client identity paths are supplied through `SPRING_APPLICATION_JSON` using the exact nested property names. This avoids assuming that an underscore-delimited environment variable maps to a hyphenated Spring property. The example uses explicit YAML placeholder variables for the other paths. Check the patches before applying them.

Rollouts are **not atomic across services**: the first patch creates a temporary mismatch between plaintext and TLS peers, and calls may fail until all three roles are updated. The initially applied workloads also briefly run plaintext. This transition is acceptable only in the isolated exercise, not on a shared network. Apply all three patches before waiting for readiness; don't wait for the registry alone to make the entire mesh healthy.

```{.powershell .numberLines}
$patches = Join-Path $bookRoot 'docs\suiren\examples\kubernetes-tls'
kubectl --context=$ctx --namespace=$ns patch deployment/grpc-registry --type=strategic --patch-file "$patches/registry-patch.yaml"
if ($LASTEXITCODE -ne 0) { throw 'Registry patch failed.' }
kubectl --context=$ctx --namespace=$ns patch statefulset/inventory-server --type=strategic --patch-file "$patches/server-patch.yaml"
if ($LASTEXITCODE -ne 0) { throw 'Server patch failed.' }
kubectl --context=$ctx --namespace=$ns patch deployment/inventory-client --type=strategic --patch-file "$patches/client-patch.yaml"
if ($LASTEXITCODE -ne 0) { throw 'Client patch failed.' }
kubectl --context=$ctx --namespace=$ns rollout status deployment/grpc-registry --timeout=10m
if ($LASTEXITCODE -ne 0) { throw 'Registry TLS rollout failed.' }
kubectl --context=$ctx --namespace=$ns rollout status statefulset/inventory-server --timeout=15m
if ($LASTEXITCODE -ne 0) { throw 'Server TLS rollout failed.' }
kubectl --context=$ctx --namespace=$ns rollout status deployment/inventory-client --timeout=10m
if ($LASTEXITCODE -ne 0) { throw 'Client TLS rollout failed.' }
```

Inspect Pod logs and readiness again. In another terminal, with the same context and namespace, forward shard zero's gRPC listener to host loopback; stop it with Ctrl+C after the tests. The server verifies the **client certificate**, not the network address of this port-forward. `grpcurl` uses the CA and the logical `inventory` authority to check the server; the request is a read-only list and may return no products.

```{.powershell .numberLines}
kubectl --context=$ctx --namespace=$ns port-forward --address 127.0.0.1 pod/inventory-server-0 19091:9091
```

Back in the first terminal, run from the pinned workshop root with `$d` still set. The positive call must succeed with exit code zero; each negative call must fail for the stated certificate or hostname reason. A timeout, refused connection, missing tool, or failed port-forward is **not** evidence that the security policy rejected a peer. If the positive call fails, stop and diagnose before interpreting any negative result.

```{.powershell .numberLines}
$base = @('-import-path', '.\proto\src\main\proto', '-proto', 'inventory.proto', '-max-time', '5')
$rpc = 'com.workshop.grpc.inventory.InventoryService/ListProducts'
grpcurl @base -cacert "$d/ca.crt" -cert "$d/client.crt" -key "$d/client.key" -authority inventory -d '{}' localhost:19091 $rpc
$LASTEXITCODE
# Negative: correct server trust and name, but no client certificate.
grpcurl @base -cacert "$d/ca.crt" -authority inventory -d '{}' localhost:19091 $rpc
$LASTEXITCODE
# Negative: an unrelated trust anchor, even with a client identity.
grpcurl @base -cacert "$d/other-ca.crt" -cert "$d/client.crt" -key "$d/client.key" -authority inventory -d '{}' localhost:19091 $rpc
$LASTEXITCODE
# Negative: trusted chain, but a name absent from the certificate.
grpcurl @base -cacert "$d/ca.crt" -cert "$d/client.crt" -key "$d/client.key" -authority wrong.invalid -d '{}' localhost:19091 $rpc
$LASTEXITCODE
```

To compare **server-authenticated TLS without required client certificates**, set the listener and client flags to false on all three workloads, then wait for their rollouts again. Certificates remain configured for the clients, but listeners no longer require them. As above, this rolling transition can interrupt calls and belongs only in the disposable cluster.

```{.powershell .numberLines}
kubectl --context=$ctx --namespace=$ns set env deployment/grpc-registry GRPC_TLS_SERVER_MUTUAL_TLS=false
if ($LASTEXITCODE -ne 0) { throw 'Registry update failed.' }
kubectl --context=$ctx --namespace=$ns set env statefulset/inventory-server GRPC_TLS_SERVER_MUTUAL_TLS=false GRPC_REGISTRY_TLS_MUTUAL_TLS=false
if ($LASTEXITCODE -ne 0) { throw 'Server update failed.' }
kubectl --context=$ctx --namespace=$ns set env deployment/inventory-client GRPC_TLS_MUTUAL_TLS=false
if ($LASTEXITCODE -ne 0) { throw 'Client update failed.' }
kubectl --context=$ctx --namespace=$ns rollout status deployment/grpc-registry --timeout=10m
if ($LASTEXITCODE -ne 0) { throw 'Registry rollout failed.' }
kubectl --context=$ctx --namespace=$ns rollout status statefulset/inventory-server --timeout=15m
if ($LASTEXITCODE -ne 0) { throw 'Server rollout failed.' }
kubectl --context=$ctx --namespace=$ns rollout status deployment/inventory-client --timeout=10m
if ($LASTEXITCODE -ne 0) { throw 'Client rollout failed.' }
```

Reestablish the shard port-forward if the Pod was replaced. The previously missing-client-certificate call should now succeed with the trusted CA and `inventory` authority; the unrelated-CA and wrong-authority calls should still fail. Optionally pipe an empty input line to `openssl s_client -connect 127.0.0.1:19091 -servername inventory -verify_hostname inventory -CAfile "$d/ca.crt" -verify_return_error -alpn h2 -tls1_3` and repeat with `-tls1_2`. Confirm a verified TLS 1.3 handshake and a protocol-related TLS 1.2 failure, not merely a network error. These are point-in-time checks of the forwarded listener, not proof of certificate rotation, authorization, or all network paths.

### Recovery, Cleanup, and Evidence

The Kubernetes manifests above do **not** mount a persistent volume or enable journal persistence. Replacing a shard Pod can therefore lose its in-memory state; do not present that as recovery. To observe same-volume journal replay and an immediate idempotent retry separately, the workshop provides an isolated **container**, not Kubernetes, drill. Stop conflicting port-forwards, confirm the ports and prerequisites documented in the workshop README, and run from its root:

```{.powershell .numberLines}
pwsh -NoLogo -NoProfile -File .\scripts\container-smoke.ps1 -Engine podman
```

It creates its own local network and volume, configures one shard for persistence, stops and restarts it with the same volume, checks a retry, and attempts cleanup in a `finally` block. An interrupted or forcibly terminated script can leave resources; inspect its output and remove only resources you own. The separate `tls-container-smoke.ps1` is a container exercise, not a Kubernetes TLS test; its script-specific environment binding must be checked against the installed Spring version and its actual output rather than assumed to work. A same-volume local restart demonstrates only that tested recovery scenario, not cross-host failover, power-loss durability, replication, or fencing.

### Worked Source Reading: What Does the Container Drill Actually Check?

Read `scripts/container-smoke.ps1` in the pinned workshop rather than assuming that a success message establishes every aspect of draining or recovery. The script is unchanged between the pinned revision and this working tree. It builds three images, gives its containers, network, and volume a unique suffix, and starts the registry, three shards, and a client. Only shard 0 is configured to persist to `/data/inventory.properties` on the named volume. Its readiness helper waits for HTTP 200; it does not independently prove that the shard is registered. A separate registry-watch check looks for each logical instance ID in a response containing the inventory service name.

::: {.breakable-evidence-table}
| Stage | Script action and explicit check | Limit of that observation |
| :--- | :--- | :--- |
| Initial mutations | Direct `grpcurl` calls to shard 0 create `phase5-smoke-0` with 10 units and send a client-streaming replenishment of 4. The script checks the SKU in the create response, then `itemsProcessed = 1` and `totalUnitsAdded = 4` in the replenishment summary. | These are direct shard RPCs, not commands sent through the client session. A successful response is not a power-loss test. |
| Before stopping | A server-streaming `ListProducts` response is checked for the text `"available": 14`. The script also looks for a transport metric name and selected correlation and trace values in the server logs. | The list check is a text match, not a parsed association between every returned field and a SKU. Metric-name and log-value presence do not prove exact meter counts or end-to-end tracing. |
| Stop and restart | The engine is asked to stop shard 0 with a 30-second timeout, the old container is removed, and the script waits for registry absence. It starts another shard 0 with the same volume, then waits for readiness and registry presence. | The timeout can lead the engine to force termination; the script does not measure individual in-flight RPC completion or prove that every shutdown hook finished. Registry observations do not fence another writer. |
| Retry and observation | The script resends the same replenishment payload and key, checks `itemsProcessed = 1` and `totalUnitsAdded = 0`, then checks a list response for `"available": 14`. | It does not list the recovered stock **before** the retry, assert the original response is replayed, or verify another host, a lost reply, or a power interruption. The assertions support only the observed sequence in that run. |
:::

The named volume makes state available to the replacement container on that engine; it is not replication or proof of a durable filesystem commit. The script's `finally` block attempts to remove its own containers, network, volume, and images, but cleanup calls allow failure. Check actual cleanup results rather than assuming every resource was removed. Chapter 6's controlled restart fixture separately asserts the recovered balance, version, and duplicate outcome; neither route substitutes for the other's evidence.

To inspect the script without starting an engine, PowerShell 7 can run the following from the workshop root. `-ValidateOnly` checks script syntax and selected manifest and `Containerfile` text; it exits before engine discovery or live operations. It does **not** execute the replay, test the Docker or Podman environment, or establish that a deployment is safe.

```{.powershell .numberLines}
pwsh -NoLogo -NoProfile -File .\scripts\container-smoke.ps1 -ValidateOnly
```

After collecting logs and results, stop your port-forwards. **Only if you created this namespace and confirmed its exact name and context**, delete it and its exercise resources; this also deletes its Secrets. Do not delete a namespace you did not create or use broad cluster or Podman prune commands. The following does not remove shared node images or a Podman machine.

```{.powershell .numberLines}
kubectl --context=$ctx get namespace $ns
kubectl --context=$ctx delete namespace $ns
if ($LASTEXITCODE -ne 0) { throw 'Namespace cleanup failed; investigate.' }
```

After confirming that `$d` is the uniquely created directory from this exercise and contains no files you need, remove that exact directory with `Remove-Item -LiteralPath $d -Recurse -Force`; it contains private keys and the temporary signing CA. Remove image tags only if you created them and they are not shared. Record actual observed outputs, failures, cleanup status, and skipped checks; do not turn an unavailable cluster into a claimed deployment.

### Worked Design: Join Security, Telemetry, and Drain Evidence

The workshop guide's TLS and callback-context lab asks a broader question than a handshake alone: can an operator relate a securely received request to its callback and aggregate measurements before a shard drains? Design that investigation now, even when no isolated deployment is available. The following is an **evidence plan**, not a record of a completed run. It combines the separate security walkthrough above, Chapter 10's telemetry tests, and Chapter 7's lifecycle evidence; passing those separate checks does not prove that the combined deployment behaves as expected.

Choose a disposable registry and shard, identify the exact client-to-server hop, and record its expected server name, CA, and, for mTLS, client identity. Before beginning, define the request, collection times, safe stop conditions, and resource owner. Limit access to the exercise's logs and Actuator endpoints; do not record private keys or request payloads. Treat the web and management HTTP paths as separate trust boundaries: enabling gRPC TLS does not automatically secure them.

| Stage | Evidence to collect if the exercise is later authorized | What it can and cannot establish |
| :--- | :--- | :--- |
| Baseline and trust | Record the target process, readiness, scrape time, and selected bounded transport call, outcome, and duration series. Confirm a trusted request succeeds, then try a separately identified invalid trust or identity case. | A successful RPC and a specific certificate/hostname rejection support claims about that tested hop. A timeout or connection refusal does not establish a TLS rejection; a readiness result is not proof of registry acknowledgement. |
| Correlated request | Send one request carrying an explicit valid `correlation-id`, `traceparent`, and associated valid `tracestate`. If the server telemetry logger is deliberately set to `DEBUG`, inspect its protected callback log for `correlationId` and `traceparent`; compare selected counter deltas and duration samples. | The callback log identifies the values visible in that callback, not every subsequent callback or proof of MDC cleanup. `tracestate` is propagated with its parent but is not one of those two MDC fields. Metrics aggregate calls; do not use the IDs as labels or assume unrelated traffic is absent. |
| Drain and restoration | Before stopping the selected shard, arrange to observe readiness and the registry watch separately; record actual admitted-request outcomes and any scrape obtainable while the process remains reachable. Stop only the owned shard and restore or remove only resources created for the exercise. | The implementation begins shutdown by changing lifecycle readiness, closing mutation admission, waiting within the configured drain window, attempting a flush, and completing the heartbeat stream. Observation timing can miss intermediate states; a failed scrape after termination is not a zero gauge, and a flush error or stalled flush changes what can be concluded. |

Counters can reset when a process is replaced, and concurrent calls can affect deltas. A server callback log does not show whether a particular `tracestate` was propagated: use an appropriate metadata observation or focused test for that question. Likewise, a single log entry cannot establish that a pooled thread's prior MDC was restored; Chapter 10's reused-worker and exception tests address selected cleanup cases. The transport carries context, but it does not create tracing spans. Keep results for authentication, propagation, callback scope, aggregate metrics, and draining in separate rows even if they refer to the same run.

### Common Pitfalls and Rapid Diagnosis

| Symptom | Diagnose and respond |
| :--- | :--- |
| JVM disappears with `SIGKILL` or Kubernetes reports `OOMKilled`, but logs contain no `OutOfMemoryError` | Inspect container termination reason, cgroup memory limits and usage, and node events. Heap is only part of process memory: native allocations, thread stacks, and other memory also need headroom. A kill can have other causes; verify the evidence before resizing. |
| Shutdown exceeds the grace period and drain is incomplete | Inspect the actual PID 1 and process tree. A `sh -c` wrapper that does not forward `SIGTERM` can prevent Java from receiving it; use an appropriate exec-form entrypoint or forwarding init and test `SmartLifecycle` drain within the termination grace period. A later forced kill cannot run graceful hooks. |
| Rootless container cannot write a mounted directory | Check host ownership, mapped UID/GID, directory permissions, and SELinux audit messages and labels where enabled. Select an appropriate mapping or mount labeling policy for the owned directory; do not disable SELinux or grant broad permissions as a shortcut. |
| Service cannot reach a seemingly healthy application | `localhost` refers to the caller's network namespace, not an arbitrary Pod or Service. Check listener binding, Pod and Service addresses and ports, selectors against Pod labels, EndpointSlices and readiness, then network policy and routing. |
| Slow startup restarts, or traffic reaches an unready application | Check startup, readiness, and liveness paths, ports, thresholds, and timing independently. Startup protects slow initialization, readiness gates normal Service traffic, and liveness failure can restart the container; do not use liveness as a dependency availability test without considering restart loops. |
| Changed configuration has no effect | Environment variables in an existing process do not automatically reload when their source changes. Check the actual Pod specification and application configuration source, then perform an authorized rollout or use a documented reload mechanism; a new Pod must receive the intended values. |

### Recap

- The published pinned starter lacks the runtime and container recipe; the walkthrough requires the separately supplied unpublished scaffold.
- The image packages Java and the application; a container runs an instance. Only the web port is published, while gRPC remains on container loopback.
- A skipped-test image build and an observed page are limited evidence, not a passing verification gate.
- Kubernetes adds workload and networking control, but image distribution, storage semantics, security, and failure behavior remain explicit responsibilities.
- TLS authenticates the server; mTLS additionally authenticates a client certificate. Names, trust, and application authorization remain distinct decisions.
- The example Kubernetes manifests are plaintext and in-memory until explicitly configured otherwise; an isolated same-volume restart is not cross-host failover evidence.

### Further Reading & References

- [Published starter at `2463dac`](https://github.com/jimcakalic/suiren-starter/tree/2463dac9d5e397547709e31cae6c1010d1f1b670) and [workshop README at `19ad164`](https://github.com/jimcakalic/grpc-inventory-workshop/blob/19ad164f0c0abd20fa2ef8ae2f99d3d083a97120/README.md). The unpublished scaffold is not represented by the published starter link.
- Podman: [machine setup](https://docs.podman.io/en/latest/markdown/podman-machine-init.1.html), [build](https://docs.podman.io/en/latest/markdown/podman-build.1.html), and [run and port publishing](https://docs.podman.io/en/latest/markdown/podman-run.1.html).
- Kubernetes: [Pods](https://kubernetes.io/docs/concepts/workloads/pods/), [Deployments](https://kubernetes.io/docs/concepts/workloads/controllers/deployment/), [StatefulSets](https://kubernetes.io/docs/concepts/workloads/controllers/statefulset/), [Services](https://kubernetes.io/docs/concepts/services-networking/service/), [probes](https://kubernetes.io/docs/concepts/configuration/liveness-readiness-startup-probes/), and [image availability](https://kubernetes.io/docs/concepts/containers/images/).
- [Kubernetes Secrets](https://kubernetes.io/docs/concepts/configuration/secret/), [gRPC authentication and TLS](https://grpc.io/docs/guides/auth/), [Spring Boot external configuration](https://docs.spring.io/spring-boot/reference/features/external-config.html), and [OpenSSL verification](https://docs.openssl.org/3.0/man1/openssl-verify/) explain the mechanisms; consult the versions actually deployed.
:::

## Check Your Intuition

1. Why can't a fresh checkout of the published pinned starter run this chapter's container commands as written?
2. If the image builds successfully with `-DskipTests`, what does that establish about the contract tests?
3. Why can a browser reach the web port while a host gRPC client cannot reach the example server at host `127.0.0.1:9091` through the shown mapping?
4. Why does a StatefulSet or a successful single-host smoke drill not by itself establish durable multi-host failover?
5. What must a client verify about a server certificate, and what extra check does mTLS add?
6. Why can a correctly built Podman image still result in a Kubernetes image-pull failure?
7. Would you start with a supervised process, a single-host container, or Kubernetes for one local demonstration? What additional need might justify orchestration, and what responsibility would remain?
8. How would you choose between server-authenticated TLS and mTLS for a service-to-service hop, and what must you decide if a proxy terminates TLS before the application?

## Applied Exercise: Trace and Observe

If you have the unpublished scaffold and an authorized Podman environment, draw the request path from browser to example server, labeling the host web port, container web port, adapter, and container-loopback gRPC address. Follow the worked steps, record the base revision and whether your adapter is unfinished or completed, submit `SKU-42`, and capture the observed page state and relevant startup logs before stopping your own container. Then explain which part of the path actually ran and which claims require separate tests. If the scaffold or environment is unavailable, do the diagram and evidence analysis as a design exercise; do not report an imagined run.

## Verification Gate

Report the image build, container startup, browser observation, cleanup, and normal Maven verification as separate outcomes: passed, failed, or not run, with the working-tree state and any environmental blocker. For the unmodified scaffold, describe the pending lookup as expected unfinished behavior, not a passing contract test. If you implement the adapter, rebuild the image before repeating the browser observation and run `mvn -B -fae clean verify` separately in that starter working copy; report the actual test and gate results without changing the original contract tests. No Kubernetes operation is required for this exercise.

## Optional Workshop Exercise: Deployment and Trust

In an approved isolated environment, follow the namespace and mTLS walkthrough, record the five Pods and the three shard indices, and explain what each readiness result does and does not establish. Record the successful trusted RPC, the three distinct negative checks, and the changed result without a client certificate in TLS-only mode. Trace which identity and trust each connection uses. If you cannot run the drill, draw that trust map and explain the expected evidence instead; mark it **not run**. Stop and clean up only your own resources. Separately compare the Kubernetes in-memory restart with the container script's same-volume journal exercise, without claiming either establishes cross-host failover.

## Applied Exercise: Read the Container Replay and Drain Drill

Without launching containers, trace the pinned script from the volume and shard configuration through the two replenishment summaries. Create an evidence table naming the requested stop, registry checks, RPC destination, observed stock checks, and the specific retry key and payload. Explain why the two summaries differ, what additional pre-retry observation would strengthen the recovery claim, and which events the script does not establish about in-flight work, process termination, and storage failure. Run `-ValidateOnly` if PowerShell 7 is available and record its actual result separately from the live drill; otherwise mark both as **not run**. Describe how you would verify cleanup of only the resources you own, then compare your reasoning with Appendix B.

## Applied Exercise: Design a Secure Drain Evidence Ledger

Using the worked design above, prepare a table for an mTLS request followed by an orderly stop of the receiving shard. Identify the tested hop and expected peer identities, then list the following as separate observations: a successful request, an authentication rejection, callback context, selected pre/post metric readings, readiness, registry removal, and cleanup. For each, name the source, collection time, and what would make the result inconclusive. Explain how you would check `tracestate` propagation and MDC restoration without confusing either with the callback log. Identify the safety and ownership checks required before any live run.

This is a design exercise: no deployment, certificate generation, traffic, or shutdown is required. Mark live observations **not run** if you cannot obtain them. Explain why a restarted process's counters, a missing scrape, or an old dashboard snapshot cannot fill the gaps in your ledger. Compare your reasoning with Appendix B and the separate focused test routes in Chapters 7 and 10.