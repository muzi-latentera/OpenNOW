import QtQuick
import OpenNOW

// CreteOS mode: what CreteOS learns from OpenNOW and what it can ask of it (src/crete/CreteIpc.h).
// It reads ShellStore's state on a short timer instead of hooking into ShellStore.qml, so upstream's
// frequent changes there do not need merging into our code.
Item {
    id: bridge
    required property var window
    visible: false

    readonly property bool active: typeof CreteOS !== "undefined" && CreteOS.enabled

    property bool helloSent: false
    property bool connectedSent: false
    property bool firstFrameSent: false
    property bool sawSession: false
    property bool signInShown: false
    property bool onboardingShown: false
    property bool adShown: false
    property bool finished: false
    property string lastStage: ""
    // Set when CreteOS asked for the ending: cancelled, closed or left-running.
    property string requestedEnding: ""
    property bool statsShown: false
    property bool muted: false
    property real signedOutSince: 0
    property real errorSince: 0

    SessionSetupProgress { id: setup; session: ShellStore.activeSession }

    function settingsList() {
        return [
            {key: "stats", label: "Stream statistics", kind: "toggle", value: statsMode() !== "off"},
            {key: "statsMode", label: "Stream statistics", kind: "choice", value: statsMode()},
            {key: "mute", label: "Mute", kind: "toggle", value: muted},
            {key: "microphone", label: "Microphone", kind: "toggle", value: ShellStore.microphoneEnabled === true},
            {key: "antiAfk", label: "Anti-AFK", kind: "toggle", value: ShellStore.antiAfkEnabled === true},
            {key: "frameGeneration", label: "Frame generation", kind: "toggle", value: frameGenerationOn()},
        ]
    }

    // OpenNOW's statistics: off, compact or detailed (Ctrl+N cycles them; CreteOS's menu follows).
    function statsMode() {
        const overlay = String(AppController.overlay || "")
        if (overlay === "stream-stats-expanded" || overlay === "desktop-stream-stats-expanded") return "detailed"
        if (overlay === "stream-stats" || overlay === "desktop-stream-stats") return "compact"
        return "off"
    }
    property string lastStatsMode: "off"

    function frameGenerationOn() {
        return String(ShellStore.settings.frameGenerationMode || "off") !== "off"
    }

    // The live settings OpenNOW can change by itself (its own shortcuts, a failed microphone): report them.
    property bool lastMicrophone: false
    property bool lastAntiAfk: false
    property bool lastFrameGeneration: false
    function reportLiveChanges() {
        const microphone = ShellStore.microphoneEnabled === true
        const antiAfk = ShellStore.antiAfkEnabled === true
        const frameGeneration = frameGenerationOn()
        if (microphone !== lastMicrophone) { lastMicrophone = microphone; CreteOS.setting("microphone", microphone) }
        if (antiAfk !== lastAntiAfk) { lastAntiAfk = antiAfk; CreteOS.setting("antiAfk", antiAfk) }
        if (frameGeneration !== lastFrameGeneration) { lastFrameGeneration = frameGeneration; CreteOS.setting("frameGeneration", frameGeneration) }
        const mode = statsMode()
        if (mode !== lastStatsMode) {
            lastStatsMode = mode
            statsShown = mode !== "off"
            CreteOS.setting("statsMode", mode)
            CreteOS.setting("stats", mode !== "off")
        }
    }

    function quitNow() {
        if (finished) return
        finished = true
        window.applicationCloseConfirmed = true
        AppController.quitApplication()
    }

    function endAndQuit(reason, message) {
        CreteOS.ended(reason, message || "")
        quitNow()
    }

    function showStats(on) { showStatsMode(on ? "compact" : "off") }
    function showStatsMode(mode) {
        const prefix = window.desktopSurfaceActive ? "desktop-stream-stats" : "stream-stats"
        statsShown = mode !== "off"
        AppController.showOverlay(mode === "detailed" ? prefix + "-expanded" : mode === "compact" ? prefix : "")
        // Reported by reportLiveChanges once the overlay has changed.
    }

    function tick() {
        if (!active || finished) return
        const now = Date.now()
        if (!helloSent && ShellStore.ready) {
            CreteOS.hello(settingsList())
            helloSent = true
        }
        if (!helloSent) return
        reportLiveChanges()

        // Things only the player can do in our window: CreteOS uncloaks it for them.
        // OpenNOW is showing its sign-in or account screen (not while a saved sign-in is restored).
        if (!ShellStore.signedIn && ["sign-in", "accounts", "profile-pin"].indexOf(AppController.route) >= 0) {
            if (signedOutSince === 0) signedOutSince = now
            if (!signInShown && now - signedOutSince > 2500) {
                signInShown = true
                CreteOS.attention("sign-in")
            }
        } else {
            signedOutSince = 0
        }
        if (!onboardingShown && window.onboardingVisible) {
            onboardingShown = true
            CreteOS.attention("onboarding")
        }
        if (!adShown && AppController.overlay === "queue-ad") {
            adShown = true
            CreteOS.attention("ad")
        }
        // Another GeForce NOW game is running on this account: as on Android, end it and start ours.
        if (AppController.overlay === "session-conflict" && !ShellStore.streamBusy) {
            CreteOS.stage("Ending your other GeForce NOW game…", 0)
            ShellStore.resolveSessionConflict("new")
        }

        const session = ShellStore.activeSession
        if (session) {
            sawSession = true
            const name = setup.title
            const position = setup.queued ? setup.queuePosition : 0
            const key = name + "|" + position
            if (!firstFrameSent && key !== lastStage) {
                lastStage = key
                CreteOS.stage(name, position)
            }
            if (!connectedSent && ShellStore.streamerStatus === "streaming") {
                connectedSent = true
                CreteOS.connected()
            }
            const streamer = ShellStore.streamer
            if (!firstFrameSent && streamer && streamer.firstFrameLatencyMs !== undefined
                    && streamer.firstFrameLatencyMs !== null) {
                firstFrameSent = true
                CreteOS.firstFrame()
                if (statsShown) showStats(true)
            }
        }

        // The session is over (ours, the server's, or an error).
        // Close game waits until the cloud rig is released, as OpenNOW's own quit does.
        const settled = requestedEnding !== "closed" || CoreClient.allocationsSettled === true
        if (sawSession && !session && !ShellStore.streamBusy && !ShellStore.sessionRecoveryPending && settled) {
            const failed = ShellStore.streamState === "error"
            endAndQuit(requestedEnding !== "" ? requestedEnding : failed ? "error" : "ended",
                       failed ? (ShellStore.streamMessage || ShellStore.lastError) : "")
            return
        }
        // Failed before a session existed (unavailable game, account limits, network).
        if (!session && ShellStore.streamState === "error" && !ShellStore.streamBusy
                && !ShellStore.sessionRecoveryPending && AppController.overlay !== "session-conflict") {
            if (errorSince === 0) errorSince = now
            if (now - errorSince > 1500) {
                CreteOS.error(ShellStore.streamMessage || ShellStore.lastError || "GeForce NOW could not start the game.")
                endAndQuit(requestedEnding !== "" ? requestedEnding : "error", ShellStore.streamMessage || ShellStore.lastError)
            }
        } else {
            errorSince = 0
        }
        // Asked to end with nothing (left) to stop.
        if (requestedEnding !== "" && !session && !ShellStore.streamBusy && !ShellStore.pendingLaunchParams)
            endAndQuit(requestedEnding)
    }

    Timer { interval: 200; repeat: true; running: bridge.active && !bridge.finished; onTriggered: bridge.tick() }

    // The stream's figures every 5 s, for the game page's "Last measured streams" in CreteOS.
    Timer {
        interval: 5000; repeat: true; running: bridge.active && !bridge.finished
        onTriggered: bridge.reportFigures()
    }
    function reportFigures() {
        const live = ShellStore.streamer || ({})
        if (live.status !== "streaming") return
        const number = value => { const n = Number(value); return isFinite(n) && n >= 0 ? n : undefined }
        const figures = {}
        const put = (key, value) => { const n = number(value); if (n !== undefined) figures[key] = n }
        put("fps", live.framesPerSecond)
        put("latencyMs", live.latencyMs !== undefined ? live.latencyMs : live.pingMs)
        put("lossPercent", ShellStore.connectionHealth.lastLoss)
        put("bitrateMbps", live.receiveBitrateMbps !== undefined ? live.receiveBitrateMbps : live.bitrateMbps)
        put("framesLost", (ShellStore.streamDropCounts || {}).videoDropCount)
        if (Object.keys(figures).length > 0) CreteOS.stats(figures)
    }

    // A stop that never settles must not keep CreteOS waiting.
    Timer {
        id: stopDeadline
        interval: 25000
        onTriggered: bridge.endAndQuit(bridge.requestedEnding !== "" ? bridge.requestedEnding : "ended",
                                        "GeForce NOW did not confirm the session ended.")
    }

    Connections {
        target: bridge.active ? CreteOS : null
        function onCancelRequested() {
            bridge.requestedEnding = "cancelled"
            if (ShellStore.activeSession || ShellStore.streamBusy || ShellStore.pendingLaunchParams) {
                ShellStore.stopStreamingSession()
                stopDeadline.restart()
            } else {
                bridge.endAndQuit("cancelled")
            }
        }
        function onDisconnectRequested(closeGame) {
            if (closeGame) {
                // Close game: release the cloud rig (RTSP teardown and CloudMatch stop).
                bridge.requestedEnding = "closed"
                ShellStore.stopStreamingSession()
                stopDeadline.restart()
            } else {
                // Leave it running: stop only our stream; launching the game again resumes it.
                bridge.requestedEnding = "left-running"
                ShellStore.stopNativeStreamer("crete-leave-running")
                bridge.endAndQuit("left-running")
            }
        }
        function onSettingsRequested() {
            for (const item of bridge.settingsList()) CreteOS.setting(item.key, item.value)
        }
        function onSetRequested(key, value) {
            if (key === "statsMode") {
                bridge.showStatsMode(["off", "compact", "detailed"].indexOf(String(value)) >= 0 ? String(value) : "off")
            } else if (key === "stats") {
                bridge.showStats(value === true)
            } else if (key === "mute") {
                bridge.muted = value === true
                ShellStore.sendNativeCommand("setAudioMuted", {muted: bridge.muted})
                CreteOS.setting("mute", bridge.muted)
            } else if (key === "microphone") {
                // Reported by reportLiveChanges once OpenNOW's microphone request settles.
                if ((value === true) !== (ShellStore.microphoneEnabled === true) && ShellStore.microphoneCanToggle)
                    ShellStore.toggleMicrophone()
            } else if (key === "antiAfk") {
                ShellStore.antiAfkEnabled = value === true
            } else if (key === "frameGeneration") {
                if ((value === true) !== bridge.frameGenerationOn()) ShellStore.toggleFrameGeneration()
            }
        }
    }
}
