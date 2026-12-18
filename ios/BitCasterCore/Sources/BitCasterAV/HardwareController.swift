import BitCasterCore
import Combine
import Foundation
import GameController

/// Maps hardware keyboard keys (Arrow keys / WASD, Z/K = B, X/J = A, Shift/Tab = Select,
/// Return = Start, Escape = Menu) to `JoypadButtons`.
///
/// Tracks individual held keys so releasing one alias (e.g. `D`) while holding another
/// (e.g. Right Arrow) never prematurely releases the shared joypad direction.
public struct KeyboardMapper: Sendable {
    private var heldKeyCodes: Set<Int> = []
    private var heldIdentifiers: Set<String> = []
    private var shiftHeld: Bool = false

    public init() {}

    /// Maps a `GCKeyCode` to its `JoypadButtons` binding, or `nil` if unbound.
    public static func button(for keyCode: GCKeyCode) -> JoypadButtons? {
        switch keyCode {
        case .upArrow, .keyW:
            return .up
        case .downArrow, .keyS:
            return .down
        case .leftArrow, .keyA:
            return .left
        case .rightArrow, .keyD:
            return .right
        case .keyZ, .keyK:
            return .b
        case .keyX, .keyJ:
            return .a
        case .leftShift, .rightShift, .tab:
            return .select
        case .returnOrEnter, .keypadEnter:
            return .start
        default:
            return nil
        }
    }

    /// Returns `true` if `keyCode` triggers the in-game pause/menu overlay.
    public static func isMenuKey(_ keyCode: GCKeyCode) -> Bool {
        keyCode == .escape
    }

    /// Maps a normalized character or named key string (`"up"`, `"down"`, `"left"`, `"right"`,
    /// `"return"`, `"tab"`, `"shift"`, `"w"`, `"a"`, `"s"`, `"d"`, `"z"`, `"x"`, `"j"`, `"k"`)
    /// to its `JoypadButtons` binding.
    public static func button(forCharacter character: String) -> JoypadButtons? {
        switch character.lowercased() {
        case "w", "up", "arrowup", "\u{F700}":
            return .up
        case "s", "down", "arrowdown", "\u{F701}":
            return .down
        case "a", "left", "arrowleft", "\u{F702}":
            return .left
        case "d", "right", "arrowright", "\u{F703}":
            return .right
        case "z", "k":
            return .b
        case "x", "j":
            return .a
        case "\t", "tab", "shift":
            return .select
        case "\r", "\n", "return", "enter":
            return .start
        default:
            return nil
        }
    }

    /// Returns `true` if `character` represents Escape / Menu.
    public static func isMenuCharacter(_ character: String) -> Bool {
        switch character.lowercased() {
        case "\u{1B}", "escape", "esc":
            return true
        default:
            return false
        }
    }

    /// Maps a macOS hardware virtual keyCode (`NSEvent.keyCode`) to a `GCKeyCode`.
    public static func gcKeyCode(forMacVirtualKeyCode keyCode: UInt16) -> GCKeyCode? {
        switch keyCode {
        case 126: return .upArrow
        case 125: return .downArrow
        case 123: return .leftArrow
        case 124: return .rightArrow
        case 13:  return .keyW
        case 0:   return .keyA
        case 1:   return .keyS
        case 2:   return .keyD
        case 6:   return .keyZ
        case 7:   return .keyX
        case 40:  return .keyK
        case 38:  return .keyJ
        case 48:  return .tab
        case 56:  return .leftShift
        case 60:  return .rightShift
        case 36:  return .returnOrEnter
        case 76:  return .keypadEnter
        case 53:  return .escape
        default:  return nil
        }
    }

    /// Updates state for a `GCKeyCode`. Returns `true` if the key is a mapped gameplay key.
    @discardableResult
    public mutating func setKey(_ keyCode: GCKeyCode, pressed: Bool) -> Bool {
        guard Self.button(for: keyCode) != nil else { return false }
        let raw = Int(keyCode.rawValue)
        if pressed {
            heldKeyCodes.insert(raw)
        } else {
            heldKeyCodes.remove(raw)
        }
        return true
    }

    /// Updates state for a character/named key string. Returns `true` if the key is a mapped gameplay key.
    @discardableResult
    public mutating func setCharacter(_ character: String, pressed: Bool) -> Bool {
        let normalized = character.lowercased()
        guard Self.button(forCharacter: normalized) != nil else { return false }
        if pressed {
            heldIdentifiers.insert(normalized)
        } else {
            heldIdentifiers.remove(normalized)
        }
        return true
    }

    /// Tracks Shift modifier key state (maps to `.select`).
    public mutating func setShiftPressed(_ pressed: Bool) {
        shiftHeld = pressed
    }

    /// Releases all tracked keyboard keys.
    public mutating func releaseAll() {
        heldKeyCodes.removeAll()
        heldIdentifiers.removeAll()
        shiftHeld = false
    }

    /// Combined `JoypadButtons` currently held on the keyboard.
    public var buttons: JoypadButtons {
        var mask: JoypadButtons = []
        for raw in heldKeyCodes {
            if let button = Self.button(for: GCKeyCode(rawValue: CFIndex(raw))) {
                mask.insert(button)
            }
        }
        for key in heldIdentifiers {
            if let button = Self.button(forCharacter: key) {
                mask.insert(button)
            }
        }
        if shiftHeld {
            mask.insert(.select)
        }
        return mask
    }
}

/// Manages Bluetooth / USB / MFi game controllers (`GCController`) and hardware keyboard input
/// (`GCKeyboard` + explicit key forwarding) across iOS, iPadOS, and macOS.
public final class HardwareControllerManager: ObservableObject, @unchecked Sendable {
    @Published public private(set) var connectedControllerName: String?
    @Published public private(set) var connectedControllerNames: [String] = []
    @Published public private(set) var buttons: JoypadButtons = []

    /// Fired whenever the combined controller + keyboard button mask changes.
    public var onButtonsChanged: ((JoypadButtons) -> Void)?

    /// Fired when the controller Home/Menu button or keyboard Escape is pressed.
    public var onMenuPressed: (() -> Void)?

    /// Deadzone for mapping left thumbstick axes to digital D-pad directions.
    public var thumbstickDeadzone: Float = 0.28

    private let lock = NSLock()
    private var keyboardMapper = KeyboardMapper()
    private var lastCombinedButtons: JoypadButtons = []
    private var homeWasPressed: Bool = false
    private var shoulderMenuChordActive: Bool = false
    private var observers: [NSObjectProtocol] = []

    public init() {
        registerObservers()
        refreshControllers()
        attachCoalescedKeyboard()
    }

    deinit {
        for observer in observers {
            NotificationCenter.default.removeObserver(observer)
        }
        observers.removeAll()
    }

    /// Synchronously polls all connected gamepads and tracked keyboard state.
    public func pollButtons() -> JoypadButtons {
        let controllerMask = sampleConnectedControllers()
        lock.lock()
        let keyboardMask = keyboardMapper.buttons
        let combined = controllerMask.union(keyboardMask)
        let changed = combined != lastCombinedButtons
        lastCombinedButtons = combined
        lock.unlock()

        if changed {
            publishButtons(combined)
        }
        return combined
    }

    /// Releases all tracked keyboard inputs (for example on window deactivation or pause).
    public func releaseKeyboard() {
        lock.lock()
        keyboardMapper.releaseAll()
        lock.unlock()
        recomputeAndNotify()
    }

    /// Feeds a `GCKeyCode` press/release (for UIKit `pressesBegan`/`pressesEnded` or SwiftUI hooks).
    /// Returns `true` if handled as a gameplay or menu key.
    @discardableResult
    public func handleKey(keyCode: GCKeyCode, isDown: Bool) -> Bool {
        if KeyboardMapper.isMenuKey(keyCode) {
            if isDown {
                triggerMenu()
            }
            return true
        }
        lock.lock()
        let handled = keyboardMapper.setKey(keyCode, pressed: isDown)
        lock.unlock()
        if handled {
            recomputeAndNotify()
        }
        return handled
    }

    /// Feeds a character or named key string (e.g. `"w"`, `"z"`, `"up"`, `"return"`, `"escape"`).
    /// Returns `true` if handled as a gameplay or menu key.
    @discardableResult
    public func handleKey(character: String, isDown: Bool) -> Bool {
        if KeyboardMapper.isMenuCharacter(character) {
            if isDown {
                triggerMenu()
            }
            return true
        }
        lock.lock()
        let handled = keyboardMapper.setCharacter(character, pressed: isDown)
        lock.unlock()
        if handled {
            recomputeAndNotify()
        }
        return handled
    }

    /// Feeds a macOS `NSEvent.keyCode` (`UInt16`) press or release.
    /// Returns `true` if handled as a gameplay or menu key.
    @discardableResult
    public func handleMacVirtualKeyCode(_ keyCode: UInt16, isDown: Bool) -> Bool {
        guard let gcKey = KeyboardMapper.gcKeyCode(forMacVirtualKeyCode: keyCode) else {
            return false
        }
        return handleKey(keyCode: gcKey, isDown: isDown)
    }

    /// Feeds Shift modifier state (maps to `.select`).
    public func handleShiftChanged(_ isPressed: Bool) {
        lock.lock()
        keyboardMapper.setShiftPressed(isPressed)
        lock.unlock()
        recomputeAndNotify()
    }

    // MARK: - Notification Observers

    private func registerObservers() {
        let center = NotificationCenter.default

        observers.append(
            center.addObserver(
                forName: .GCControllerDidConnect,
                object: nil,
                queue: .main
            ) { [weak self] notification in
                if let controller = notification.object as? GCController {
                    self?.configureController(controller)
                }
                self?.refreshControllers()
            }
        )

        observers.append(
            center.addObserver(
                forName: .GCControllerDidDisconnect,
                object: nil,
                queue: .main
            ) { [weak self] _ in
                self?.refreshControllers()
                self?.recomputeAndNotify()
            }
        )

        observers.append(
            center.addObserver(
                forName: .GCKeyboardDidConnect,
                object: nil,
                queue: .main
            ) { [weak self] _ in
                self?.attachCoalescedKeyboard()
            }
        )

        observers.append(
            center.addObserver(
                forName: .GCKeyboardDidDisconnect,
                object: nil,
                queue: .main
            ) { [weak self] _ in
                self?.releaseKeyboard()
            }
        )
    }

    private func refreshControllers() {
        let controllers = GCController.controllers()
        for controller in controllers {
            configureController(controller)
        }
        let names = controllers.map { Self.displayName(for: $0) }
        DispatchQueue.main.async { [weak self] in
            guard let self else { return }
            self.connectedControllerNames = names
            self.connectedControllerName = names.first
        }
    }

    private static func displayName(for controller: GCController) -> String {
        if let name = controller.vendorName?.trimmingCharacters(in: .whitespacesAndNewlines),
           !name.isEmpty
        {
            return name
        }
        return controller.productCategory
    }

    private func configureController(_ controller: GCController) {
        if let extended = controller.extendedGamepad {
            extended.valueChangedHandler = { [weak self] gamepad, element in
                guard let self else { return }
                if let home = gamepad.buttonHome, element === home {
                    if home.isPressed && !self.homeWasPressed {
                        self.homeWasPressed = true
                        self.triggerMenu()
                    } else if !home.isPressed {
                        self.homeWasPressed = false
                    }
                } else {
                    // Fallback menu chord (L1 + R1) for controllers without a dedicated Home button.
                    let chord = gamepad.leftShoulder.isPressed && gamepad.rightShoulder.isPressed
                    if chord && !self.shoulderMenuChordActive {
                        self.shoulderMenuChordActive = true
                        self.triggerMenu()
                    } else if !chord {
                        self.shoulderMenuChordActive = false
                    }
                }
                self.recomputeAndNotify()
            }
        } else if let micro = controller.microGamepad {
            micro.allowsRotation = true
            micro.reportsAbsoluteDpadValues = true
            micro.valueChangedHandler = { [weak self] gamepad, element in
                guard let self else { return }
                if element === gamepad.buttonMenu && gamepad.buttonMenu.isPressed {
                    self.triggerMenu()
                }
                self.recomputeAndNotify()
            }
        }
    }

    private func attachCoalescedKeyboard() {
        guard let keyboardInput = GCKeyboard.coalesced?.keyboardInput else { return }
        keyboardInput.keyChangedHandler = { [weak self] _, _, keyCode, pressed in
            self?.handleKey(keyCode: keyCode, isDown: pressed)
        }
    }

    // MARK: - Polling & Publishing

    private func sampleConnectedControllers() -> JoypadButtons {
        var mask: JoypadButtons = []
        let deadzone = thumbstickDeadzone

        for controller in GCController.controllers() {
            if let pad = controller.extendedGamepad {
                // D-Pad
                if pad.dpad.up.isPressed    { mask.insert(.up) }
                if pad.dpad.down.isPressed  { mask.insert(.down) }
                if pad.dpad.left.isPressed  { mask.insert(.left) }
                if pad.dpad.right.isPressed { mask.insert(.right) }

                // Left thumbstick -> digital D-Pad
                let sx = pad.leftThumbstick.xAxis.value
                let sy = pad.leftThumbstick.yAxis.value
                if sy > deadzone  { mask.insert(.up) }
                if sy < -deadzone { mask.insert(.down) }
                if sx < -deadzone { mask.insert(.left) }
                if sx > deadzone  { mask.insert(.right) }

                // Face buttons: A/B primary, plus ergonomic X->B and Y->A aliases
                if pad.buttonA.isPressed || pad.buttonY.isPressed { mask.insert(.a) }
                if pad.buttonB.isPressed || pad.buttonX.isPressed { mask.insert(.b) }

                // Select & Start
                if pad.buttonOptions?.isPressed == true {
                    mask.insert(.select)
                }
                if pad.buttonMenu.isPressed {
                    mask.insert(.start)
                }
            } else if let micro = controller.microGamepad {
                if micro.dpad.up.isPressed    { mask.insert(.up) }
                if micro.dpad.down.isPressed  { mask.insert(.down) }
                if micro.dpad.left.isPressed  { mask.insert(.left) }
                if micro.dpad.right.isPressed { mask.insert(.right) }
                if micro.buttonA.isPressed    { mask.insert(.a) }
                if micro.buttonX.isPressed    { mask.insert(.b) }
            }
        }

        return mask
    }

    private func recomputeAndNotify() {
        _ = pollButtons()
    }

    private func publishButtons(_ next: JoypadButtons) {
        onButtonsChanged?(next)
        if Thread.isMainThread {
            self.buttons = next
        } else {
            DispatchQueue.main.async { [weak self] in
                self?.buttons = next
            }
        }
    }

    private func triggerMenu() {
        if Thread.isMainThread {
            self.onMenuPressed?()
        } else {
            DispatchQueue.main.async { [weak self] in
                self?.onMenuPressed?()
            }
        }
    }
}
