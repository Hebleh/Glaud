// The sound for trying Glaud on a Mac without a person, see mac.py.
//
//   sound play <time> <device>=<file> ...   plays each file into a sound device, all at that Unix time, or at once if it is 0
//   sound microphones                       "on" if any program uses one of the Mac's real microphones, otherwise "off"
//
// Neither of them records anything, so neither needs a permission.
import AVFoundation
import CoreAudio

func values<T: BitwiseCopyable>(_ id: AudioObjectID, _ what: AudioObjectPropertySelector, _ empty: T, _ scope: AudioObjectPropertyScope = kAudioObjectPropertyScopeGlobal) -> [T] {
    var address = AudioObjectPropertyAddress(mSelector: what, mScope: scope, mElement: 0), size: UInt32 = 0
    guard AudioObjectGetPropertyDataSize(id, &address, 0, nil, &size) == 0, size > 0 else { return [] }
    var found = [T](repeating: empty, count: Int(size) / MemoryLayout<T>.stride)
    return AudioObjectGetPropertyData(id, &address, 0, nil, &size, &found) == 0 ? found : []
}

func text(_ id: AudioObjectID, _ what: AudioObjectPropertySelector) -> String? {
    var address = AudioObjectPropertyAddress(mSelector: what, mScope: kAudioObjectPropertyScopeGlobal, mElement: 0), size = UInt32(MemoryLayout<CFString?>.size)
    var found: Unmanaged<CFString>?
    return AudioObjectGetPropertyData(id, &address, 0, nil, &size, &found) == 0 ? found?.takeRetainedValue() as String? : nil
}

let devices = values(AudioObjectID(kAudioObjectSystemObject), kAudioHardwarePropertyDevices, AudioObjectID(0))
let arguments = CommandLine.arguments.dropFirst()

if arguments.first == "microphones" {
    let on = devices.contains { device in
        let kind = values(device, kAudioDevicePropertyTransportType, UInt32(0)).first ?? 0
        let isPretend = [kAudioDeviceTransportTypeVirtual, kAudioDeviceTransportTypeAggregate].contains(kind)
        let hears = !values(device, kAudioDevicePropertyStreams, AudioObjectID(0), kAudioObjectPropertyScopeInput).isEmpty
        return !isPretend && hears && values(device, kAudioDevicePropertyDeviceIsRunningSomewhere, UInt32(0)).first == 1
    }
    print(on ? "on" : "off")
    exit(0)
}

guard arguments.first == "play", arguments.count > 2 else { print("sound play <time> <device>=<file> ... | sound microphones"); exit(1) }
let players = try arguments.dropFirst(2).map { given in
    let parts = given.split(separator: "=", maxSplits: 1).map(String.init)
    guard let device = devices.first(where: { text($0, kAudioObjectPropertyName) == parts[0] }) else { print("There is no \(parts[0])"); exit(1) }
    let player = try AVAudioPlayer(contentsOf: URL(fileURLWithPath: parts[1]))
    player.currentDevice = text(device, kAudioDevicePropertyDeviceUID)
    player.prepareToPlay()
    return player
}
let wait = max(0.5, (Double(arguments.dropFirst().first!) ?? 0) - Date().timeIntervalSince1970)
let starts = players.map { $0.deviceCurrentTime + wait } // each device has a clock of its own
for (player, start) in zip(players, starts) { player.play(atTime: start) }
print(Date().timeIntervalSince1970 + wait)
fflush(stdout)
while players.contains(where: \.isPlaying) { RunLoop.current.run(until: Date().addingTimeInterval(0.1)) }
