import Foundation

/// Keeps the native core from being torn down while another thread is reading it, and remembers a
/// background save that was asked for but hasn't run yet.
public final class CoreGate: @unchecked Sendable {
    private let lock = NSLock()
    private var closed = false
    private var saving = false

    public init() {}

    /// Runs `block` against a live core, or returns `nil` once it is closed.
    public func use<T>(_ block: () throws -> T) rethrows -> T? {
        lock.lock()
        defer { lock.unlock() }
        if closed {
            return nil
        }
        return try block()
    }

    public func requestSave() {
        lock.lock()
        defer { lock.unlock() }
        saving = true
    }

    /// Runs the requested save. Does nothing if it already ran, or if `close` took it over.
    public func save(_ block: () -> Void) {
        lock.lock()
        defer { lock.unlock() }
        if !closed && saving {
            saving = false
            block()
        }
    }

    /// Waits for any running `use`, then runs `teardown`. `unsaved` runs if a requested save never did.
    public func close(unsaved: () -> Void, teardown: () -> Void) {
        lock.lock()
        defer { lock.unlock() }
        if closed {
            return
        }
        closed = true
        if saving {
            saving = false
            unsaved()
        }
        teardown()
    }
}
