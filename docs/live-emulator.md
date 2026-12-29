# Live emulator on Roger's machine

A private Android emulator on a Linux machine, for agents running on that same
machine. It is the same virtual device as the emulator job on GitHub Actions:
Android 14 (API 34) on a Pixel 6 profile, with no window. Its back camera
shows the same still picture, `testing/src/main/resources/reference/picture.jpg`.

## What Roger does

1. Create a separate account without sudo for the emulator and the agents.
2. In that account, clone the repository and run:

   ```
   bash scripts/live-emulator.sh check
   ```

   It changes nothing. Its output has no names, paths or addresses, so it can be
   pasted into chat.
3. Fix each `BLOCKED` item with the command under it, from an account with sudo.
   The script never uses sudo itself.
4. Install the SDK, the emulator and the virtual device:

   ```
   bash scripts/live-emulator.sh install
   ```

   This downloads the SDK to `~/Android/Sdk`, which takes about 3 GB. Set
   `ANDROID_SDK_DIR` for every command to put it elsewhere. It also points the
   checkout's `local.properties` at that SDK and runs one build.

5. Run Claude Code Remote Control as a systemd system service, so that it comes back
   after a restart, a crash or a long network outage. These settings matter:

   ```
   [Unit]
   Wants=network-online.target
   After=network-online.target

   [Service]
   User=ACCOUNT
   WorkingDirectory=WORKSPACE
   ExecStart=CLAUDE remote-control --name android-emulator --capacity 2
   Restart=always
   RestartSec=30
   NoNewPrivileges=yes
   CPUWeight=50
   MemoryHigh=8G
   MemoryMax=9G

   [Install]
   WantedBy=multi-user.target
   ```

   Replace `ACCOUNT`, `WORKSPACE` and `CLAUDE` with the account's name, its workspace
   folder and the full path of its `claude` command. Sign in and accept the Remote
   Control questions once in a terminal first. `CPUWeight` and the memory limits
   protect other services on the machine, and they cover the emulator too.

## What agents run

A cloud thread starts a Remote Control session on the machine and gives it these
commands. If the machine is off or not connected, use GitHub Actions instead.

```
exports="$(bash scripts/live-emulator.sh start)" && eval "$exports"
bash scripts/launch-smoke.sh
bash scripts/live-emulator.sh stop
```

- `start` prints the `export` lines that point `adb` and Gradle at this emulator.
  Run the first line again in each new shell: it reuses a running emulator.
- `start` returns when the home screen has stayed in front for about 15 seconds. If
  Android says that an app is not responding, it taps **Wait**.
- Each boot starts with clean data. For a clean device, `stop` and then `start`.
- All agents share the one emulator, `emulator-5584`. `start` refuses while
  another emulator is running in the account, because each one takes about 5 GB of memory.
- The log is `~/.android/avd/sheep-counter.log`.

## Limits

- The emulator, the agents and the app builds have all the access of the account
  they run under. That is why it needs its own account.
- The agents and the emulator can reach the home network. Roger chose not to block it
  for now. `IPAddressDeny` in the service can block it.
- Do not register the machine as a GitHub Actions runner. Any
  branch or pull request that runs a workflow could then run code on the machine.
- Agents work on the machine itself, through Claude Code Remote Control. Agents on
  other machines cannot reach the emulator.
- The emulator runs at low priority, but a build or a boot can still load every
  processor. Stop the emulator when you finish. Stopping the service also stops it.
