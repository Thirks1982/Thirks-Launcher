# Phase 2 Cube baseline

The owner supplied read-only shell results from their Cube. Model AFTGAZL, firmware PS7719.5896N, Home on Fire 1.5.2 with its HijackService enabled, and 3840×2160 at 59.94 Hz with a 1920×1080 logical size override. The owner observed that the mapped key felt faster than physical Home and accepted modest delay for the first independent launcher build. The sample logs did not capture the activity transition. Physical latency and the independent redirect remain unmeasured.

Record the firmware build from **Settings → My Fire TV → About**, the remote model and mapped key, the HDMI output mode, the Home on Fire version, the target launcher version and the enabled redirection settings. Include the foreground app and whether playback is active. If using ADB from a computer on the Cube's LAN, connect only with device-owner authorization. No persistent debugging or privileged helper is required for the video baseline.

## Capture

1. Film the remote and TV in the same constant-frame-rate shot at 120 fps or above if available. Use the original capture frame rate when annotating slow-motion footage.
2. Record stock Home with Home on Fire paused. Restore the prior settings and record Home on Fire physical Home and the existing mapped shortcut against the same target launcher. Use the same foreground app and warm the destination before each batch. Record at least 30 attempts per path and reset to the same starting screen each time.
3. Mark the first frame of the visible button press, first visible cover frame if any and first stable launcher frame with the focus highlight. Verify D-pad response immediately after arrival. If it responds only later, mark that trial separately with the focus behavior and avoid treating the first visible frame as usable. Allow up to 10 seconds for arrival. Log missed or duplicate redirects, Amazon Home flashes and escape failures, including any ambiguous press.
4. Record cold, boot and standby trials separately. Check the upstream Amazon Home escape and Settings recovery once each before repeating tests. Restore the original setup after the session.

The timing tool accepts frame annotations. The rows below are examples only. Use one file per capture rate and distinct path labels for each condition.

```csv
path,press_frame,usable_frame,cover_frame,outcome
stock-home-warm,10,50,,ok
home-on-fire-home-warm,100,270,115,ok
home-on-fire-key-warm,350,380,,duplicate
home-on-fire-home-warm,500,,,miss
```

```sh
python3 tools/summarize_baseline.py trials.csv --fps 120
```

The tool reports median and nearest-rank p95 for observed frames, with misses and duplicates reported alongside them. Keep raw footage or per-trial notes for flashes, escape failures and timing uncertainty. At 120 fps each frame is about 8.3 ms. Do not infer an OS or service delay from a cover frame alone.

## Redirect proof prerequisites

Use the Cube results to select a verified key and identify credible Amazon-window signals. Validate cover behavior and escape on the Cube before enabling automatic redirection. Evaluate cold and warm results separately, and keep timing analysis offline. The existing Home on Fire behavior is the baseline, and the proposed ThirksLauncher redirect still requires on-device proof.
