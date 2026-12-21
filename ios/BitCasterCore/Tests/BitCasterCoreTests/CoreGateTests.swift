import BitCasterCore
import Foundation
import Testing

@Suite("CoreGate")
struct CoreGateTests {
    private final class EventLog: @unchecked Sendable {
        private let lock = NSLock()
        private var entries: [String] = []

        func append(_ event: String) {
            lock.lock()
            entries.append(event)
            lock.unlock()
        }

        var snapshot: [String] {
            lock.lock()
            defer { lock.unlock() }
            return entries
        }
    }

    private func closeGate(_ gate: CoreGate, log: EventLog) {
        gate.close(
            unsaved: { log.append("fallback") },
            teardown: { log.append("teardown") }
        )
    }

    @Test func aSaveThatRanIsNotRepeated() {
        let log = EventLog()
        let gate = CoreGate()
        gate.requestSave()
        gate.save { log.append("save") }
        closeGate(gate, log: log)
        #expect(log.snapshot == ["save", "teardown"])
    }

    @Test func closingFirstSavesTheLatestSnapshotOnce() {
        let log = EventLog()
        let gate = CoreGate()
        gate.requestSave()
        closeGate(gate, log: log)
        gate.save { log.append("save") }
        closeGate(gate, log: log)
        #expect(log.snapshot == ["fallback", "teardown"])
        #expect(gate.use { 1 } == nil)
    }

    @Test func leavingWithoutASaveRequestDoesNotSave() {
        let log = EventLog()
        closeGate(CoreGate(), log: log)
        #expect(log.snapshot == ["teardown"])
    }

    @Test func teardownWaitsForTheCoreToBeFree() {
        let log = EventLog()
        let gate = CoreGate()
        let entered = DispatchSemaphore(value: 0)
        let release = DispatchSemaphore(value: 0)
        let readerDone = DispatchSemaphore(value: 0)
        let closerDone = DispatchSemaphore(value: 0)

        DispatchQueue.global(qos: .userInitiated).async {
            _ = gate.use {
                entered.signal()
                release.wait()
                log.append("read")
            }
            readerDone.signal()
        }

        #expect(entered.wait(timeout: .now() + 5) == .success)

        DispatchQueue.global(qos: .userInitiated).async {
            closeGate(gate, log: log)
            closerDone.signal()
        }

        // Closer must remain blocked while reader holds the gate.
        #expect(closerDone.wait(timeout: .now() + .milliseconds(80)) == .timedOut)
        #expect(log.snapshot.isEmpty)

        release.signal()
        #expect(readerDone.wait(timeout: .now() + 5) == .success)
        #expect(closerDone.wait(timeout: .now() + 5) == .success)
        #expect(log.snapshot == ["read", "teardown"])
    }

    @Test func concurrentUseSaveAndCloseRunsTeardownOnceAndNeverUsesAfterClose() {
        for _ in 0..<25 {
            let gate = CoreGate()
            let stateLock = NSLock()
            var teardownCount = 0
            var saveCount = 0
            var useAfterTeardown = false

            let group = DispatchGroup()

            for i in 0..<6 {
                group.enter()
                DispatchQueue.global(qos: .userInitiated).async {
                    defer { group.leave() }
                    _ = gate.use {
                        stateLock.lock()
                        if teardownCount > 0 {
                            useAfterTeardown = true
                        }
                        stateLock.unlock()
                        if i == 0 {
                            Thread.sleep(forTimeInterval: 0.002)
                        }
                    }
                }
            }

            gate.requestSave()

            group.enter()
            DispatchQueue.global(qos: .userInitiated).async {
                defer { group.leave() }
                gate.save {
                    stateLock.lock()
                    saveCount += 1
                    stateLock.unlock()
                }
            }

            for _ in 0..<3 {
                group.enter()
                DispatchQueue.global(qos: .userInitiated).async {
                    defer { group.leave() }
                    gate.close(
                        unsaved: {
                            stateLock.lock()
                            saveCount += 1
                            stateLock.unlock()
                        },
                        teardown: {
                            stateLock.lock()
                            teardownCount += 1
                            stateLock.unlock()
                        }
                    )
                }
            }

            #expect(group.wait(timeout: .now() + 5) == .success)
            #expect(teardownCount == 1)
            #expect(saveCount == 1)
            #expect(!useAfterTeardown)
            #expect(gate.use { 42 } == nil)
        }
    }
}
