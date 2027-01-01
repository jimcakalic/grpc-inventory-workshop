# Chapter 6: Durability Through Snapshots and Mementos

*Part II: Deterministic State & Single-Node Correctness*

::: lecture
## Learning Objectives

After this chapter, you should be able to define a coherent shard snapshot, explain the order between a state mutation, persistence, and acknowledgement, distinguish atomic replacement from durable storage, and describe what the current journal does after a write failure.

## Lecture Notes: Mementos, Ordering, and Recovery

In-memory objects are fast, but their state does not survive process failure or application termination. If a shard restarts with an empty ledger, a client retry can be evaluated against different state and versions can go backward. Persistence is therefore not “serialize some fields”; it is a boundary that must preserve the state required to continue the same business contract.

Do not make `InventoryItem` open a file or know a properties format. The domain owns invariants and immutable snapshots; a persistence collaborator owns encoding, filesystem operations, and startup restore. In this workshop, the existing `InventoryStore` is the domain-facing contract, `PersistentInventoryStore` decorates the in-memory implementation, and `InventorySnapshotJournal` plus `InventorySnapshotPropertiesCodec` own the local file representation. There is no `SnapshotStore` interface in the current repository; do not teach one as though it were already implemented.

### Distilled Mechanics: What a Snapshot Must Contain

An `InventorySnapshot` includes SKU, name, available/reserved/allocated quantities, version, and update time. An `InventoryStoreState` groups the sorted product snapshots with retry records. Each retry record retains its internal command key, prior successful snapshot, and original record time. The codec writes a format version and validates product counts, duplicate SKUs, duplicate retry keys, required fields, timestamps, and snapshot invariants when restoring.

The pair of product state and retry history matters. If stock returns as eight units but the record for a successful two-unit reservation is missing, replay can reserve another two. If the record is restored with a new timestamp, an old key can receive a new retention window that it never had. The persisted state must preserve both values and the original time boundary. A snapshot is an immutable memento, not a mutable object graph or a license to expose setters.

### Worked Commit Timeline in the Current Store

The current persistent wrapper uses one `ReentrantLock` for mutation ordering. A successful call proceeds as follows:

1. `PersistentInventoryStore` acquires its commit lock and checks whether a prior journal failure has disabled writes.
2. The in-memory delegate applies the operation to its ledger and records an eligible successful idempotency snapshot.
3. Still under the lock, the wrapper exports product snapshots and unexpired retry records as one `InventoryStoreState`.
4. `InventorySnapshotJournal` creates a temporary file beside the target, writes the properties through `Files.newOutputStream`, and closes that stream. It then opens a separate `FileChannel` on the temporary file and calls `force(true)`.
5. It calls `Files.move` with `ATOMIC_MOVE` and `REPLACE_EXISTING`; only after the wrapper returns does the mutation method return its success to the RPC adapter.

The lock gives one process an ordered sequence: a later mutation cannot write its snapshot before an earlier mutation finishes its write. This is a conservative and understandable commit protocol, but it serializes mutations to unrelated SKUs and holds a global lock during file I/O. If persistence were moved to an asynchronous writer, the design would need ordered sequence numbers, a serialized commit queue, or another protocol so a late older snapshot cannot replace a newer one. “Keep I/O out of locks” is a useful default, not permission to discard commit ordering.

![Figure 6.1: The workshop's persistent store snapshots product and retry state through a local journal.](../figures/ch06-atomic-snapshot.svg)

### Process Failure, Atomic Move, and Storage Durability

Writing directly over the only snapshot file can expose a truncated file if application termination interrupts the write. A temporary file in the same parent directory avoids modifying the visible target until the new representation has been written. The current journal writes through `Files.newOutputStream`, closes that stream, then opens a separate `FileChannel` and calls `force(true)`. Java SE 21 describes its local-storage guarantee for changes made to the file since that channel was created. Because the channel is opened after the stream writes, this call does not establish that those earlier writes were forced; that limitation is not evidence that data loss was observed. A design that writes through the same channel it later forces would bring those writes within the API's stated local-storage guarantee. The journal then requests atomic replacement.

`ATOMIC_MOVE` is not a universal promise. Java SE specifies that the provider either performs an atomic filesystem operation or throws `AtomicMoveNotSupportedException`; with `ATOMIC_MOVE`, other move options are ignored, and behavior when the destination exists is implementation-specific. The current code does not fall back to a non-atomic copy. Keeping the temp file beside the target makes a same-file-store move more likely, but does not prove a provider supports it.

Even when the move is atomic to observers, that statement concerns the namespace transition, not every power-loss scenario. The code invokes `force(true)` on a channel opened after the temporary file was written through a stream, so the API contract does not establish that those earlier stream writes were forced. The code also does not separately force the parent directory entry after the move. Java's portable API therefore does not justify a blanket guarantee for every filesystem, controller, remote volume, or sudden power loss. State what was tested: a local restart/replay against the configured filesystem, not universal hardware durability.

![Figure 6.2: Temporary-file replacement preserves the previous visible snapshot until a supported atomic move.](../figures/ch06-atomic-rename.svg)

### Worked Recovery Example: Stock and Retry Time

Assume the journal initially contains `SKU-42` with 10 available, 0 reserved, 0 allocated, version 0. A reservation of two units changes the snapshot to 8 available, 2 reserved, version 1. The tracker then records the internal command key, that resulting snapshot, and a record time `t₁`. One complete `InventoryStoreState` therefore contains both the version-1 product snapshot and its retry record; it is not two separately acknowledged files.

If the shard is restarted at `t₁ + 4 minutes`, the codec restores the product and the original timestamp. A retry with the same internal key is a `Duplicate` result and does not change version or quantities. The default retention window ends at `t₁ + 5 minutes`; after it expires, the old retry record is not restored or is removed on lookup, and a later identical request may execute as a new mutation if the current stock and version permit it. The original timestamp—not restart time—defines this boundary. This example demonstrates restart replay for one journal owner, not that another host can take ownership safely.

### Snapshot Format and Startup Validation

The current properties codec starts with `format=1` and explicit counts for products and idempotency records. Each product entry stores SKU, name, three stock balances, version, and update time; each retry entry stores its internal key, record time, and prior snapshot. Indices make the repeated fields explicit instead of relying on a serialized Java object graph. The decoder rejects a missing required property, unsupported format, negative or excessive counts, duplicate SKU, duplicate internal key, malformed number, malformed timestamp, and memento invariant violation.

This is validation, not a general schema migration framework. A future format 2 needs a deliberate reader or migration path for format 1 before deployment. Extra unknown properties are not a substitute for version compatibility, and the one-million entry limit bounds decoded collection sizes but is not a complete limit on the bytes accepted by `Properties.load`. Tests should cover each declared rejection and the exact supported upgrade path rather than assuming any file edit can be repaired automatically.

#### Worked Journal Upgrade and Rollback Matrix

The following is a **proposed** migration, not a feature in the current codec. Assume a V1 reader/writer handles only `format=1`; a V2 reader is deliberately implemented and tested to read both formats, and its normal writer emits `format=2`. A reader must validate products, versions, retry records, recorded times, and their meaning—not merely accept a format number.

| Journal writer → subsequent reader | Expected behavior | Rollout or rollback decision |
| :--- | :--- | :--- |
| V1 → V1 | Reads the supported format 1 state. | Existing behavior, subject to the filesystem limits above. |
| V1 → V2 | Reads format 1 only if the proposed V2 decoder and migration preserve its meaning. | Deploy and test this reader before allowing format 2 writes. |
| V2 → V2 | Reads format 2 if the proposed decoder supports the written variant. | Verify restart, retry outcomes, original expiry, and invalid-file rejection. |
| V2 → V1 | Current V1 decoder rejects `format=2`; it does not migrate or ignore that version. | Direct binary rollback is blocked once format 2 is written unless a separately tested conversion or compatible write mode is available. |

An expand–migrate–contract rollout can first deploy a new reader that still writes format 1, provided **every** accepted state and retry record remains representable with unchanged meaning in format 1. Only after all possible readers and rollback procedures are ready should a single fenced owner begin writing format 2. A format-1 rollback writer must not silently discard format-2-only state or overwrite a newer journal. If lossless downgrade is impossible, stop and reconcile or keep the newer reader; restoring an old backup alone can discard acknowledged mutations and retry records since that backup. Backup recovery requires an explicitly tested reconciliation policy, not an assumption that rollback rewinds safely.

Use fixtures written by each actual version and assert both successful and rejected reader/writer combinations, including restart with an unexpired pre-upgrade key and its original timestamp. Test fingerprint and outcome version compatibility from Chapter 4 as well as file format compatibility: a file that parses can still break retry semantics. These tests establish only the stated migration cases, not power-loss durability or distributed fencing.

### Failure Stage Matrix

| Failure point | Visible journal target | In-memory delegate | What a later process can restore |
| :--- | :--- | :--- | :--- |
| Before a temporary file is fully written | Prior target remains | Mutation already ran | Prior committed state; the client may not know whether the new mutation took effect before termination |
| After `force(true)` returns on the separately opened channel but before move | Prior target remains; a pending temp may be left behind | Mutation already ran | Prior committed state; the separate-channel call does not establish that earlier stream writes were forced, and startup reads the target, not the pending temp |
| After successful move but before the RPC reply arrives | New target is visible to the running process | Mutation ran | The new state and eligible retry record may be restored if the moved file is exposed and valid after restart; the current force sequence does not establish that earlier stream writes reached storage |
| Provider rejects `ATOMIC_MOVE` | Code reports a persistence failure and does not fall back | Mutation already ran | The prior target is expected to remain for a rejected operation; the running store is poisoned and does not roll back its delegate |

The table separates three states that are often collapsed: what the caller observed, what the in-memory process changed, and what the journal can restore. For example, “the client timed out” cannot tell whether the move happened. The idempotency record resolves a later retry only if it was included in the replacement snapshot and the same store owner is used. If a durable commit fails while the process remains live, the current wrapper rejects later mutations, but `inspect` and `list` can still read the delegate's uncommitted state. That behavior is why the exercise asks separately about next writes and reads.

### Acknowledgement and Write Failure

The wrapper acknowledges a successful changed mutation only after its synchronous journal write and replacement call return. That ordering does not prove that the current separate-channel `force(true)` covered the earlier stream writes or that every storage layer has durably retained them. A write failure is surfaced as `IllegalStateException`; the wrapper remembers the failure and later mutations and `flush()` fail closed. However, the delegate mutation happened before the write. The wrapper does not roll that in-memory change back, and its current `inspect` and `list` methods do not check the failure flag. The live process may therefore expose a state that was not committed to the journal even though the mutating RPC received an error. This is not a transaction spanning memory and disk.

A stronger design could stage a candidate state, persist it before publishing it, or restore the last committed memento and make all reads unavailable after an uncertain write. Each choice changes latency and concurrency. The current test verifies that later writes fail after a persistence error; it does not prove rollback or that reads are fenced. A chapter exercise should name this limitation and test the policy it proposes.

### Restart and Ownership Limits

`PersistentInventoryStore` loads the journal in its constructor before the store is exposed to RPC handlers. Valid state restores products and retry timestamps; expired retry records are filtered against the original timestamps. Unsupported format versions, malformed values, duplicate keys, or duplicate SKUs fail restoration rather than silently constructing partial state. The journal is local and intended for one shard process. Two active owners writing the same path can overwrite one another; a shared volume is not a fencing protocol. A local file also does not replicate state to another host or prove automatic failover.

The default profile remains in-memory. Durable mode is opt-in through `grpc.inventory.persistence.enabled` and should use a shard-specific path. Persisting a snapshot can support restart recovery when the same state is available, but if the disk or node is lost, the state is lost too unless another replication mechanism exists.

### Trade-Offs and Limits

Whole-state snapshots are simple to inspect and restore, but their write cost grows with product and retry-record count. A journal or database can reduce write amplification, but then log truncation, replay ordering, schema evolution, and compaction become additional correctness obligations. Synchronous writes make the acknowledgement boundary easier to explain and increase latency. A local snapshot is suitable for a teaching demonstration of restart recovery; it is not a distributed consensus log.

### Decision Comparison: One Contract, Different Storage Boundaries

Compare storage choices using the reservation in the recovery example: from 10 available at version 0 to 8 available and 2 reserved at version 1, with the successful retry record and its original time `t₁`. The **target contract** for this comparison is stronger than the current wrapper: a committed reservation makes both the new stock/version and retry record recoverable together; a definite abort leaves both at their prior committed values. An unexpired retry after restart returns the prior outcome without another deduction. Success is acknowledged only after the chosen commit boundary meets the explicitly stated durability and failure assumptions. A lost reply or uncertain commit result is not proof of abort; resolve it against recovered authoritative state before accepting another mutation.

| Choice | Commit, restart, and rollback | Cost and limitation |
| :--- | :--- | :--- |
| Current opt-in whole-state snapshot | One exported memento contains stock and eligible retry records, and success follows replacement. Restart reads the target; a failed write poisons later mutations but does not roll back the already changed delegate or fence its reads. | Rewrites the state under a global lock. The separately opened force channel does not establish that earlier stream writes were forced; atomic move and power-loss behavior remain subject to the earlier qualifications. It does not fully meet the target contract. |
| Proposed transactional database | In one isolated transaction, conditionally update the stock/version and insert the corresponding unique retry key, outcome, and original time; commit both before acknowledgement. A definite abort exposes neither change, while restart and an ambiguous commit require querying the recovered database before retrying. | Adds a database, transaction contention, operations, backup and recovery obligations. Isolation, uniqueness, acknowledgement durability, and storage failure behavior depend on the chosen engine and configuration; a transaction alone does not provide replication or safe failover. |
| Proposed append-only journal | An ordered, recoverable commit record can represent the stock change and retry outcome together. Recovery applies complete committed records in order, rejects or handles incomplete tails under a specified protocol, and resolves an uncertain commit before serving mutations. | Avoids rewriting the entire state for each change, but needs record framing, integrity checks, ordering, durable commit rules, replay and compaction. A log append alone is not an atomic transaction or a power-loss guarantee. |

For either proposal, concurrency control must prevent two simultaneous uses of the same retry key from both deducting stock; separate independently committed stock and retry writes recreate the original inconsistency. Publishing a mutable in-memory view before commit can also expose an aborted value. A staged snapshot with a tested publish/restore policy could instead pursue the target contract, but would still need a justified filesystem durability protocol. Binary rollback or restoring an older backup is a different operation from aborting an uncommitted transaction: it can discard acknowledged stock changes and retry records unless a tested reconciliation preserves them.

Choose based on workload and failure scope rather than a universal ranking. A small single-owner demonstration may accept the current snapshot's simplicity and stated limits. If write amplification or concurrency becomes a measured problem and the stronger contract is required, evaluate a transactional database or a properly designed journal against operational cost, configured durability, restart tests, and failure injection; neither is implemented by this workshop.

### Worked Test Fixture: Restart and Retry

In the separate pinned workshop, `inventory-server/src/test/java/com/workshop/inventory/server/domain/PersistentInventoryStoreTest.java` contains `restoresBalancesVersionsAndRetryKeysWithoutDeductingTwice`. Its `@TempDir` supplies an isolated journal; `store(clock, "restart.properties")` creates a fresh delegate and tracker against that path, and the fixed clock keeps the retry inside the five-minute retention window. The fixture creates `SKU-1` with 12 units, reserves four with key `reserve-once` and expected version `1`, then constructs a second store using the same clock and journal. Before reading the assertions, predict the row after each operation:

| Observation | Available | Reserved | Version | Result |
| :--- | ---: | ---: | ---: | :--- |
| After the first reservation | 8 | 4 | 2 | `Applied` |
| After restart and the same retry | 8 | 4 | 2 | `Duplicate` with the prior snapshot |

From the workshop root, run `mvn -B -fae -pl inventory-server -am test` and find that named test in the server's test report. The test should pass without a running server or a copied solution. It establishes local restart and replay in the test environment, not power-loss durability or failover. The existing `disablesFurtherMutationsAfterACommitFailure` checks later writes and `flush`, but does not assert what reads return. A starter implementation needs its own store, journal, and test fixture; the workshop's package and private `store` test method are not present there.

### Recap

- Persist products, versions, and retry records together, including original retry timestamps.
- Capture a coherent memento and preserve mutation/write order before acknowledging success.
- The workshop writes a sibling temp file through a stream, then calls `force(true)` on a separately opened channel; Java SE does not establish that this forces the earlier stream writes. Atomic-move support and power-loss guarantees are separately qualified.
- Persistence failure occurs after in-memory mutation in the current wrapper; it is not rollback, and reads are not fenced by the failure flag.
- Local storage supports single-owner restart recovery, not replication or automatic cross-host failover.

### Further Reading & References
* Oracle. (n.d.). *Files (Java SE 21)*. <https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/nio/file/Files.html>
* Oracle. (n.d.). *FileChannel (Java SE 21)*. <https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/nio/channels/FileChannel.html>
* Gamma, E., Helm, R., Johnson, R., & Vlissides, J. (1994). *Design Patterns: Elements of Reusable Object-Oriented Software*. Addison-Wesley.
* Martin, R. C. (2003). *Agile Software Development, Principles, Patterns, and Practices*. Pearson.
:::

## Check Your Intuition
*(Answers and reasoning appear in Appendix B.)*

1. Why must inventory and retry records be restored from one coherent snapshot?
2. How does a memento preserve state without adding public setters to the aggregate?
3. What does `ATOMIC_MOVE` say about replacement, and what does it not prove about power-loss durability?
4. After the current wrapper's journal write fails, what may the live process still expose, and what do later mutations do?

## Cleanroom Brief

Persist and restore product balances, reserved/allocated quantities, versions, and retry history while keeping file encoding outside the domain aggregate. State the single-owner and filesystem assumptions in the exercise report.

## Invariants

- In the current opt-in implementation, acknowledgement follows the snapshot write and replacement call returning; that is not proof that the separate-channel force covered earlier stream writes or that all storage failures are survived.
- Restart restores product state, versions, and original retry timestamps from one state memento.
- A failed replacement does not intentionally overwrite the prior visible target; provider-specific atomic move support is an explicit prerequisite.
- No exercise claims rollback, power-loss durability, replication, or failover unless its implementation and test establish that scope.

## Portable Prompt Contract
```text
Task: Implement or analyze a local inventory snapshot boundary using immutable state mementos.

Invariants:
- Product balances, versions, and retry records are captured and restored together.
- Retry expiry uses the original recorded timestamp.
- A persistence failure has an explicit, tested read and write policy.

Constraints:
- Java 21, explicit store/journal responsibilities, immutable records, no reflection or Lombok.
- Keep storage encoding outside the domain aggregate.
- Qualify ATOMIC_MOVE support, filesystem durability, single-owner assumptions, and the difference between restart recovery and replication.

Verification:
- Test restart/replay, expiry, malformed state, write failure, and the actual post-failure read policy.
```

## Applied Exercise: Audit the Commit Boundary

Draw the current sequence from delegate mutation through retry-record update, state export, temporary-file write, `force(true)`, move, and RPC acknowledgement. Mark which work occurs while `PersistentInventoryStore` holds its global commit lock. Then propose one alternative that moves slow I/O outside that lock and specify the ordering mechanism needed to prevent an older snapshot from replacing a newer one.

## Applied Exercise: State the Recovery Claim

Design a restart test with an initial product, a successful reservation, and an immediate retry after constructing a new store from the same journal. Assert stock, reserved quantity, version, and duplicate behavior. Add a second test with a write failure and assert both the next mutation result and what `inspect`/`list` return. Do not call the first test cross-host failover or the second test rollback unless those behaviors are implemented.

Use the worked restart fixture as a starting point for your own tests. For a design-only route, submit the predicted observations and failure-policy assertions without claiming an executable test.

## Applied Exercise: Choose a Commit Boundary

Use the 10-to-8 reservation and target contract in the decision comparison. Compare the current opt-in snapshot with a proposed transactional database or append-only journal:

1. What must be committed together, and what should an unexpired retry return after restart? Where does the current snapshot fall short of the target?
2. Contrast a definite abort before commit with a lost reply or uncertain commit. What may reads and later mutations do before the outcome is resolved, and why is restoring an older backup not automatically a safe rollback?
3. Choose a design for a growing single-owner shard and justify it using write cost, concurrency, operational burden, and a stated durability assumption. Name two tests that would distinguish the chosen design's guarantees from the current restart fixture.

## Prompt Clinic (Common Trap)

Adding a serializer annotation to a domain object does not define a coherent commit boundary. Likewise, a successful `Files.move` call is not a portable statement that every filesystem metadata update will survive every power-loss event.

## Tiered Hints

1. Treat product and retry records as one versioned `InventoryStoreState` memento.
2. Keep the temporary file beside the target, identify which channel receives writes and which channel is forced, request `ATOMIC_MOVE`, and handle unsupported replacement explicitly rather than silently downgrading. Do not treat the current later-opened channel as proof that earlier stream writes were forced.
3. Mutation-before-write failure can leave memory and disk divergent; choose rollback, staged publication, or read-unavailable behavior and test it.

## Verification Gate

Run the journal and persistent-store tests, including a real temporary-directory restart. Run `mvn -B -fae clean verify` when the implementation is complete. Report actual filesystem, PMD, and JaCoCo evidence without broadening a local restart test into a distributed durability claim.
