#!/bin/bash
# Runs a private Android emulator on this Linux machine for agents working on it.
#   live-emulator.sh check     report whether this machine can host it; changes nothing
#   live-emulator.sh install   install the SDK, emulator and virtual device; safe to run again
#   live-emulator.sh start     boot it with clean data, or reuse it if it is already running
#   live-emulator.sh stop      stop it, and no other emulator
# `start` prints the `export` lines on stdout and everything else on stderr.
# Never uses sudo. See docs/live-emulator.md.
set -euo pipefail

sdk="$(realpath -m "${ANDROID_SDK_DIR:-$HOME/Android/Sdk}")"
avd_home="$(realpath -m "${ANDROID_AVD_HOME:-$HOME/.android/avd}")"
# The same virtual device as the emulator job in .github/workflows/build.yml.
image="system-images;android-34;default;x86_64"
profile=pixel_6
cores=2
avd=sheep-counter
port=5584 # adb uses the next port up
serial="emulator-$port"
boot_timeout=300
log="$avd_home/$avd.log"
kvm=/dev/kvm

# From developer.android.com/studio/install: glibc 2.31, and 16 GB of memory and
# of disk for Android Studio with the emulator. Studio alone needs 8 GB of memory,
# which leaves 8 GB for the emulator. Linux reports a little less than is fitted.
min_glibc=2.31
min_memory_gib=7
good_memory_gib=15
min_disk_gib=16
# The installed SDK is 3 GB of that.
min_disk_installed_gib=13
min_java=17

export ANDROID_AVD_HOME="$avd_home" ANDROID_HOME="$sdk"
unset ANDROID_SDK_ROOT
adb="$sdk/platform-tools/adb"
java="${JAVA_HOME:+$JAVA_HOME/bin/}java"

say() { echo "$*" >&2; }
die() { say "$*"; exit 1; }

# --- What the machine has ---

cpu_flag() { grep -m1 -owE 'vmx|svm' /proc/cpuinfo || true; }

missing_commands() {
    local name missing=()
    for name in curl unzip git "$java"; do
        command -v "$name" >/dev/null || missing+=("${name##*/}")
    done
    echo "${missing[*]}"
}

packages_fix() {
    if command -v apt-get >/dev/null; then
        echo "sudo apt-get install -y curl unzip git openjdk-21-jdk-headless"
    elif command -v dnf >/dev/null; then
        echo "sudo dnf install -y curl unzip git java-21-openjdk-devel"
    elif command -v pacman >/dev/null; then
        echo "sudo pacman -S --needed curl unzip git jdk21-openjdk"
    else
        echo "install curl, unzip, git and a Java 21 JDK with the system's package manager"
    fi
}

x11_fix() {
    if command -v apt-get >/dev/null; then
        echo "sudo apt-get install -y libx11-6"
    elif command -v dnf >/dev/null; then
        echo "sudo dnf install -y libX11"
    elif command -v pacman >/dev/null; then
        echo "sudo pacman -S --needed libx11"
    else
        echo "install the libX11 library with the system's package manager"
    fi
}

# Prints why KVM cannot be used and how to fix it. Prints nothing when it can.
kvm_problem() {
    if [ -r "$kvm" ] && [ -w "$kvm" ]; then
        return
    elif [ -e "$kvm" ]; then
        echo "present, but this account may not read and write it"
        echo "sudo usermod -aG kvm ACCOUNT   (the account that runs the emulator; then log in to it again)"
        return
    fi
    echo "missing"
    case "$(cpu_flag)" in
        vmx) echo "sudo modprobe kvm_intel   (if that fails, turn on VT-x in the BIOS)" ;;
        svm) echo "sudo modprobe kvm_amd   (if that fails, turn on SVM in the BIOS)" ;;
        *) echo "turn on VT-x (Intel) or SVM (AMD) in the BIOS; in a virtual machine, turn on nested virtualisation on its host" ;;
    esac
}

blocked=0
# item NAME VALUE [FIX]: a FIX marks the item as blocking.
item() {
    printf '%-9s %-16s %s\n' "${3:+BLOCKED}" "$1" "$2"
    if [ -n "${3:-}" ]; then
        printf '%-9s %-16s fix: %s\n' "" "" "$3"
        blocked=1
    fi
}

# Printed output gets pasted into chat: no names, paths, addresses or serial numbers.
check() {
    local value fix dir problem need major

    value="$(sed -n 's/^PRETTY_NAME=//p' /etc/os-release 2>/dev/null | tr -d '"' || true)"
    item "Distribution" "${value:-unknown}"
    item "Kernel" "$(uname -sr)"

    value="$(uname -m)" fix=""
    [ "$value" = x86_64 ] || fix="use a 64-bit Intel or AMD machine"
    item "Architecture" "$value" "$fix"

    value="$({ getconf GNU_LIBC_VERSION 2>/dev/null || true; } | awk '{ print $2 }')" fix=""
    if [ -z "$value" ] || [ "$(printf '%s\n' "$min_glibc" "$value" | sort -V | head -n 1)" != "$min_glibc" ]; then
        fix="use a distribution with glibc $min_glibc or later"
    fi
    item "glibc" "${value:-not found}" "$fix"

    # The emulator links to it even without a window, and server systems leave it out.
    value=found fix=""
    if ! PATH="$PATH:/usr/sbin:/sbin" ldconfig -p 2>/dev/null | grep -F libX11.so.6 >/dev/null; then
        value="not found" fix="$(x11_fix)"
    fi
    item "libX11" "$value" "$fix"

    value="$(systemd-detect-virt 2>/dev/null || true)"
    item "Virtualisation" "${value:-unknown}"

    value="$(sed -n 's/^model name[[:space:]]*: //p' /proc/cpuinfo | head -n 1)"
    item "CPU" "${value:-unknown}, $(nproc) threads"
    value="$(cpu_flag)"
    item "CPU flag" "${value:-no vmx or svm}"

    mapfile -t problem < <(kvm_problem)
    item "/dev/kvm" "${problem[0]:-usable}" "${problem[1]:-}"

    value="$(awk '/^MemTotal:/ { print int($2 / 1048576) }' /proc/meminfo)" fix=""
    [ "$value" -ge "$min_memory_gib" ] || fix="fit at least 8 GB"
    item "Memory" "$(awk '/^MemTotal:/ { t = $2 } /^MemAvailable:/ { a = $2 }
        END { printf "%.1f GiB, %.1f GiB available", t / 1048576, a / 1048576 }' /proc/meminfo)" "$fix"
    if [ -z "$fix" ] && [ "$value" -lt "$good_memory_gib" ]; then
        item "" "note: Android's documentation asks for 16 GB with Android Studio open too"
    fi

    dir="$sdk"
    until [ -d "$dir" ]; do dir="$(dirname "$dir")"; done
    need="$min_disk_gib"
    [ ! -d "$sdk/${image//;//}" ] || need="$min_disk_installed_gib"
    value="$(df -Pk "$dir" | awk 'NR == 2 { print int($4 / 1048576) }')" fix=""
    [ "$value" -ge "$need" ] || fix="free up $need GiB, or set ANDROID_SDK_DIR to a larger disk"
    item "SDK disk" "$value GiB free" "$fix"

    value="$(lspci 2>/dev/null | sed -nE 's/^.*(VGA compatible|3D|Display) controller: //p' | paste -sd ';' || true)"
    item "Graphics card" "${value:-unknown} (not needed)"

    value="$("$java" -version 2>&1 | sed -n 's/.*version "\([^"]*\)".*/\1/p' | head -n 1 || true)" fix=""
    major="${value%%[!0-9]*}"
    [ "${major:-0}" -ge "$min_java" ] || fix="$(packages_fix)"
    item "Java" "${value:-not found}" "$fix"

    value="$(missing_commands)"
    item "Missing commands" "${value:-none}" "${value:+$(packages_fix)}"

    echo
    if [ "$blocked" = 0 ]; then
        echo "This machine can host the emulator."
    else
        echo "This machine cannot host the emulator until the BLOCKED items are fixed."
    fi
    return "$blocked"
}

# --- Processes ---

alive() { [ -e "/proc/$1/status" ] && ! grep -qs '^State:[[:space:]]*Z' "/proc/$1/status"; }

# Our emulator is this account's process with both our device name and our port.
our_pids() {
    local dir args
    for dir in /proc/[0-9]*; do
        [ -O "$dir" ] || continue
        args="$({ tr '\0' ' ' < "$dir/cmdline"; } 2>/dev/null || true)"
        case "$args" in
            "$sdk/emulator/"*" -avd $avd -port $port "*) echo "${dir#/proc/}" ;;
        esac
    done
}

# Ends the processes and returns once they are gone.
end() {
    local pid
    for pid in "$@"; do
        kill "$pid" 2>/dev/null || true
        for _ in $(seq 40); do
            alive "$pid" || continue 2
            sleep 0.5
        done
        say "Process $pid ignored the request to stop, so it is being killed."
        kill -9 "$pid" 2>/dev/null || true
        while alive "$pid"; do sleep 0.2; done
    done
}

port_busy() {
    local hex
    hex="$(printf '%04X|%04X' "$port" "$((port + 1))")"
    # State 0A is a listening socket.
    grep -qsE "^ *[0-9]+: [0-9A-F]+:($hex) [0-9A-F]+:[0-9A-F]+ 0A " /proc/net/tcp /proc/net/tcp6
}

booted() {
    local value
    value="$(timeout 10 "$adb" -s "$serial" shell getprop sys.boot_completed 2>/dev/null 9>&- | tr -d '\r' || true)"
    [ "$value" = 1 ]
}

# --- Subcommands ---

install() {
    local root missing config
    root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
    missing="$(missing_commands)"
    [ -z "$missing" ] || die "Missing: $missing. Run: $(packages_fix)"
    [ -z "$(our_pids)" ] || die "The emulator is running. Stop it first: $0 stop"

    (cd "$root" && ANDROID_SDK_DIR="$sdk" ANDROID_SDK_EXTRA_PACKAGES="emulator $image" bash scripts/cloud-setup.sh)

    # config.ini gets its cores line last, so without it the device is incomplete.
    config="$avd_home/$avd.avd/config.ini"
    if [ -f "$avd_home/$avd.ini" ] && grep -qsx "hw.cpu.ncore=$cores" "$config"; then
        echo "Virtual device $avd is already there."
    else
        mkdir -p "$avd_home"
        echo no | "$sdk/cmdline-tools/latest/bin/avdmanager" create avd --force \
            --name "$avd" --package "$image" --device "$profile"
        sed -i '/^hw\.cpu\.ncore *=/d' "$config"
        echo "hw.cpu.ncore=$cores" >> "$config"
        echo "Virtual device $avd created."
    fi
}

started=()
end_failed_boot() {
    local pids
    mapfile -t pids < <(our_pids)
    end "${started[@]}" "${pids[@]}"
}

start() {
    local problem failure pids pid deadline
    mapfile -t problem < <(kvm_problem)
    [ "${#problem[@]}" = 0 ] || die "Cannot start: /dev/kvm is ${problem[0]}. Fix: ${problem[1]}"
    if [ ! -x "$sdk/emulator/emulator" ] || [ ! -x "$adb" ] || [ ! -f "$avd_home/$avd.ini" ]; then
        die "The emulator is not installed. Run: $0 install"
    fi

    # Two agents may start it at once: the second waits, then finds it running.
    # Nothing that outlives this script may inherit the lock, hence each 9>&-.
    exec 9>"$avd_home/$avd.lock"
    flock 9

    "$adb" start-server </dev/null >/dev/null 2>&1 9>&- || die "adb did not start. Run: $adb start-server"
    mapfile -t pids < <(our_pids)
    if [ "${#pids[@]}" -gt 0 ] && booted; then
        say "The emulator is already running. For clean data, stop and start it."
        print_exports
        return
    fi

    trap end_failed_boot EXIT
    if [ "${#pids[@]}" -gt 0 ]; then
        say "The emulator is running but has not booted yet."
        pid="${pids[0]}"
    else
        if port_busy; then
            trap - EXIT
            die "Cannot start: another program is using port $port or $((port + 1)). It was left alone."
        fi
        # -wipe-data leaves the SD card as it was. The emulator makes a new one.
        rm -f "$avd_home/$avd.avd"/sdcard.img*
        setsid "$sdk/emulator/emulator" -avd "$avd" -port "$port" -accel on -no-snapshot -wipe-data \
            -no-window -gpu swiftshader_indirect -noaudio -no-boot-anim </dev/null >"$log" 2>&1 9>&- &
        pid=$!
        started=("$pid")
    fi

    say "Waiting up to $boot_timeout seconds for the emulator to boot."
    deadline=$((SECONDS + boot_timeout))
    while true; do
        failure=""
        if ! alive "$pid"; then
            failure="The emulator stopped before it booted."
        elif booted; then
            break
        elif [ "$SECONDS" -ge "$deadline" ]; then
            failure="The emulator did not boot within $boot_timeout seconds."
        fi
        if [ -n "$failure" ]; then
            say "$failure The end of $log:"
            tail -n 40 "$log" >&2 || true
            exit 1
        fi
        sleep 2
    done
    # Dismisses the lock screen, as the emulator job does.
    timeout 10 "$adb" -s "$serial" shell input keyevent 82 >/dev/null 9>&- || true
    trap - EXIT
    say "The emulator booted. Log: $log"
    print_exports
}

print_exports() {
    printf 'export ANDROID_HOME=%q\n' "$sdk"
    printf 'export ANDROID_SERIAL=%s\n' "$serial"
    # shellcheck disable=SC2016 # the reader's shell expands $PATH
    printf 'export PATH=%q:"$PATH"\n' "$sdk/platform-tools"
}

stop() {
    local pids
    mapfile -t pids < <(our_pids)
    if [ "${#pids[@]}" = 0 ]; then
        echo "The emulator is not running."
        return
    fi
    end "${pids[@]}"
    echo "The emulator has stopped."
}

case "${1:-}" in
    check | install | start | stop) "$1" ;;
    *) say "Usage: $0 <check|install|start|stop>"; exit 2 ;;
esac
