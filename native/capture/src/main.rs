//! Streams what the computer is playing to stdout, so Glaud can record both sides of a call.
//!
//! `glaud-capture system` prints one header line, `GLAUD <sample rate> <channels>`, followed by raw
//! little-endian f32 samples. It uses WASAPI loopback on Windows and a Core Audio tap on macOS 14.6+.
//! `glaud-capture awake` keeps a Windows PC from going to sleep.
//! `glaud-capture guard <marker> <program> [arguments]` starts the program again if Glaud dies while the marker file
//! exists, which it does during a recording.
//!
//! They notice that Glaud is gone when stdin closes, so they never outlive it. For `system`, exit code 3 means
//! the output device changed (headphones plugged in, say) and the app should start a new capture.

use std::io::{self, Read, Write};
use std::process::{exit, Command, Stdio};
use std::sync::mpsc::{sync_channel, RecvTimeoutError, SyncSender};
use std::time::{Duration, Instant};

use cpal::traits::{DeviceTrait, HostTrait, StreamTrait};
use cpal::{Device, FromSample, SampleFormat, SizedSample, Stream, SupportedStreamConfig};

const DEVICE_CHANGED: i32 = 3;

fn main() {
    let result = match std::env::args().nth(1).as_deref() {
        Some("system") => {
            exit_when_stdin_closes();
            capture_system_audio()
        }
        Some("awake") => {
            keep_awake();
            let _ = io::stdin().read_to_end(&mut Vec::new());
            Ok(())
        }
        Some("guard") => guard(std::env::args().skip(2).collect()),
        _ => Err("usage: glaud-capture system|awake|guard".into()),
    };
    if let Err(message) = result {
        eprintln!("{message}");
        exit(1);
    }
}

fn guard(args: Vec<String>) -> Result<(), Box<dyn std::error::Error>> {
    let [marker, program, rest @ ..] = args.as_slice() else {
        return Err("guard needs a marker file and a program".into());
    };
    let _ = io::stdin().read_to_end(&mut Vec::new());
    std::thread::sleep(Duration::from_millis(500)); // lets go of the lock file first
    if std::path::Path::new(marker).exists() {
        Command::new(program).args(rest).stdin(Stdio::null()).stdout(Stdio::null()).stderr(Stdio::null()).spawn()?;
    }
    Ok(())
}

fn exit_when_stdin_closes() {
    std::thread::spawn(|| {
        let _ = io::stdin().read_to_end(&mut Vec::new());
        exit(0);
    });
}

fn capture_system_audio() -> Result<(), Box<dyn std::error::Error>> {
    let host = cpal::default_host();
    let device = host.default_output_device().ok_or("no audio output device")?;
    let device_id = device.id()?;
    let config = device.default_output_config()?;
    // Room for a few seconds. If Glaud ever stops reading, audio is dropped rather than blocking the audio system.
    let (sender, receiver) = sync_channel::<Vec<u8>>(1024);

    let stream = match config.sample_format() {
        SampleFormat::F32 => open::<f32>(&device, &config, sender),
        SampleFormat::I16 => open::<i16>(&device, &config, sender),
        SampleFormat::I32 => open::<i32>(&device, &config, sender),
        other => return Err(format!("unsupported sample format {other}").into()),
    }?;
    #[cfg(windows)]
    stream.play()?;
    #[cfg(target_os = "macos")]
    stream.start()?;

    let mut out = io::stdout().lock();
    writeln!(out, "GLAUD {} {}", config.sample_rate(), config.channels())?;
    out.flush()?;

    let mut last_check = Instant::now();
    loop {
        match receiver.recv_timeout(Duration::from_millis(500)) {
            Ok(bytes) => {
                out.write_all(&bytes)?;
                out.flush()?;
            }
            Err(RecvTimeoutError::Timeout) => {} // Windows sends nothing while nothing is playing
            Err(RecvTimeoutError::Disconnected) => exit(DEVICE_CHANGED),
        }
        if last_check.elapsed() > Duration::from_secs(1) {
            last_check = Instant::now();
            let current = host.default_output_device().and_then(|d| d.id().ok());
            if current.as_ref() != Some(&device_id) {
                exit(DEVICE_CHANGED);
            }
        }
    }
}

fn open<T>(device: &Device, config: &SupportedStreamConfig, sender: SyncSender<Vec<u8>>) -> Result<Stream, cpal::Error>
where
    T: SizedSample,
    f32: FromSample<T>,
{
    let on_sound = move |samples: &[T], _: &_| {
        let bytes = samples.iter().flat_map(|&s| <f32 as FromSample<T>>::from_sample_(s).to_le_bytes()).collect();
        let _ = sender.try_send(bytes);
    };
    let on_error = |error: cpal::Error| match error.kind() {
        #[cfg(windows)]
        cpal::ErrorKind::Xrun => {}
        cpal::ErrorKind::RealtimeDenied => {}
        _ => {
            eprintln!("{error}");
            exit(DEVICE_CHANGED);
        }
    };
    // Opening an output device for input is how this version of cpal requests loopback.
    #[cfg(windows)]
    return device.build_input_stream(config.clone().into(), on_sound, on_error, None);
    #[cfg(target_os = "macos")]
    return device.build_loopback_stream(config.clone().into(), on_sound, on_error, Some(Duration::from_secs(5)));
}

#[cfg(windows)]
fn keep_awake() {
    #[link(name = "kernel32")]
    extern "system" {
        fn SetThreadExecutionState(flags: u32) -> u32;
    }
    const ES_CONTINUOUS: u32 = 0x8000_0000;
    const ES_SYSTEM_REQUIRED: u32 = 0x0000_0001;
    // Lasts until this thread, and so this process, ends.
    unsafe { SetThreadExecutionState(ES_CONTINUOUS | ES_SYSTEM_REQUIRED) };
}

#[cfg(not(windows))]
fn keep_awake() {}
