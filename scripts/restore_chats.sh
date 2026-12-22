#!/data/data/ai.antigem/files/usr/bin/bash
# If invoked by a different shell or missing shebang interpreter, auto-detect and switch to bash
if [ -z "${BASH_VERSION:-}" ]; then
    if [ -n "${PREFIX:-}" ] && [ -x "$PREFIX/bin/bash" ]; then
        exec "$PREFIX/bin/bash" "$0" "$@"
    elif [ -x "/data/data/ai.antigem/files/usr/bin/bash" ]; then
        exec "/data/data/ai.antigem/files/usr/bin/bash" "$0" "$@"
    elif command -v bash >/dev/null 2>&1; then
        exec bash "$0" "$@"
    fi
fi

# ==============================================================================
# Agent Chats Restore: Antigravity (AGY), Claude Code, Codex, OpenCode
#
# Usage: restore_chats <backup.zip> [password] [--agents agy,claude,codex,opencode,dsh,kiro]
#   --agents  which agents to restore (default: every agent in the backup)
#
# Reads backups of backup_chats, also the older AGY-only ones (.gemini, or the inside of .gemini). Only the agents'
# own folders leave the archive: anything else in it is ignored. Each folder it replaces is kept first as
# <folder>.bak.<time>, so nothing is lost. Keep the folder list in sync with backup_chats and ChatBackups.kt.
# ==============================================================================
set -euo pipefail

INPUT_ZIP=""
PASSWORD=""
AGENTS=""
POSITIONAL=()
while [ $# -gt 0 ]; do
    case "$1" in
        --agents) AGENTS="${2:-}"; shift; if [ $# -gt 0 ]; then shift; fi ;;
        --agents=*) AGENTS="${1#--agents=}"; shift ;;
        --password) PASSWORD="${2:-}"; shift; if [ $# -gt 0 ]; then shift; fi ;;
        *) POSITIONAL+=("$1"); shift ;;
    esac
done
if [ ${#POSITIONAL[@]} -ge 1 ]; then INPUT_ZIP="${POSITIONAL[0]}"; fi
if [ ${#POSITIONAL[@]} -ge 2 ] && [ -z "$PASSWORD" ]; then PASSWORD="${POSITIONAL[1]}"; fi

TIMESTAMP="$(date +"%Y-%m-%d-%H-%M-%S")"
HOME_DIR="${HOME:-/data/data/ai.antigem/files/home}"
ALL_AGENTS="agy claude codex opencode dsh kiro"

agent_label() {
    case "$1" in
        agy) echo "Antigravity (AGY)" ;;
        claude) echo "Claude Code" ;;
        codex) echo "Codex" ;;
        opencode) echo "OpenCode" ;;
        dsh) echo "DeepSeek Harness" ;;
        kiro) echo "Kiro" ;;
        *) echo "$1" ;;
    esac
}

agent_paths() {
    case "$1" in
        agy) echo ".gemini" ;;
        claude) printf '%s\n' ".claude" ".claude.json" ".antigem/claude-rewinds" ".antigem/claude-attachments" ;;
        codex) echo ".codex" ;;
        opencode) printf '%s\n' ".local/share/opencode" ".config/opencode" ".antigem_bridge/opencode" ;;
        # chats, pictures and the app's dsh profile; its settings and keys (the bridge's config.json) and chat titles
        dsh) printf '%s\n' ".dsh" ".local/share/dsh/config.json" ".local/share/dsh/meta.json" ;;
        kiro) echo ".kiro" ;;
    esac
}

echo "================================================"
echo "            Agent Chats Restorer                "
echo "================================================"
echo "Input file : ${INPUT_ZIP:-<none>}"
echo "Home       : $HOME_DIR"
echo "Agents     : ${AGENTS:-everything in the backup}"
echo "================================================"

if [ -z "$INPUT_ZIP" ]; then
    echo "❌ Error: No backup archive specified."
    echo "Usage: restore_chats <path-to-zip> [password] [--agents agy,claude,codex,opencode,dsh,kiro]"
    exit 1
fi
if [ ! -f "$INPUT_ZIP" ]; then
    echo "❌ Error: Backup archive not found at '$INPUT_ZIP'!"
    exit 1
fi
if ! command -v unzip >/dev/null 2>&1; then
    echo "❌ Error: unzip is needed to restore. Install it with: pkg install unzip"
    exit 1
fi

# 1. Test the archive and the password BEFORE touching any file (stdin closed: unzip never waits for a password)
echo "[1/5] Verifying backup archive and password..."
TEST_CMD=(unzip -tqq)
if [ -n "$PASSWORD" ]; then
    TEST_CMD+=(-P "$PASSWORD")
fi
if ! TEST_OUT="$("${TEST_CMD[@]}" "$INPUT_ZIP" 2>&1 </dev/null)"; then
    if grep -qi "password" <<< "$TEST_OUT"; then
        if [ -z "$PASSWORD" ]; then
            echo "❌ Error: This backup is protected with a password. Enter its password and try again."
        else
            echo "❌ Error: Incorrect password! Failed to decrypt the backup."
        fi
    else
        echo "❌ Error: The backup file is damaged or not a zip archive:"
        tail -n 10 <<< "$TEST_OUT"
    fi
    exit 1
fi
echo "      ✅ Archive and password verified."

# 2. Extract into a private staging folder in the home (same storage, so moving folders out is instant)
echo "[2/5] Extracting archive..."
STAGE_DIR="${HOME_DIR}/.antigem_restore_chats.$$"
rm -rf "$STAGE_DIR"
mkdir -p "$STAGE_DIR"
chmod 700 "$STAGE_DIR"
trap 'rm -rf "$STAGE_DIR"' EXIT
UNZIP_CMD=(unzip -o -q)
if [ -n "$PASSWORD" ]; then
    UNZIP_CMD+=(-P "$PASSWORD")
fi
if ! "${UNZIP_CMD[@]}" "$INPUT_ZIP" -d "$STAGE_DIR" </dev/null; then
    echo "❌ Failed to extract the archive (is there enough free space?). Nothing was changed."
    exit 1
fi

# An older AGY backup zipped from inside .gemini: its folder becomes .gemini
if [ ! -d "$STAGE_DIR/.gemini" ]; then
    FOUND=$(find "$STAGE_DIR" -maxdepth 2 \( -name "antigravity-cli" -o -name "conversations" -o -name "conversation_summaries.db" \) \
        ! -path "$STAGE_DIR/.claude/*" ! -path "$STAGE_DIR/.codex/*" ! -path "$STAGE_DIR/.local/*" ! -path "$STAGE_DIR/.dsh/*" ! -path "$STAGE_DIR/.kiro/*" 2>/dev/null | head -n 1 || true)
    if [ -n "$FOUND" ]; then
        SRC="$(dirname "$FOUND")"
        case "$(basename "$FOUND")" in conversations|conversation_summaries.db) [ "$(basename "$SRC")" = "antigravity-cli" ] && SRC="$(dirname "$SRC")" ;; esac
        if [ "$SRC" = "$STAGE_DIR" ]; then
            mkdir -p "$STAGE_DIR/.gemini.tmp"
            find "$STAGE_DIR" -mindepth 1 -maxdepth 1 ! -name ".gemini.tmp" -exec mv {} "$STAGE_DIR/.gemini.tmp/" \;
            mv "$STAGE_DIR/.gemini.tmp" "$STAGE_DIR/.gemini"
        else
            mv "$SRC" "$STAGE_DIR/.gemini"
        fi
    fi
fi

# 3. Which agents to restore: the chosen ones that are in the backup
echo "[3/5] Reading what the backup holds..."
IN_BACKUP=""
for agent in $ALL_AGENTS; do
    main="$(agent_paths "$agent" | head -n 1)"
    if [ -e "$STAGE_DIR/$main" ]; then
        IN_BACKUP="$IN_BACKUP $agent"
        echo "      • $(agent_label "$agent")"
    fi
done
if [ -z "$IN_BACKUP" ]; then
    echo "❌ This archive has no agent chats in it (no .gemini, .claude, .codex, .dsh, .kiro or OpenCode folder)."
    exit 1
fi
SELECTED=""
if [ -z "$AGENTS" ]; then
    SELECTED="$IN_BACKUP"
else
    IFS=',' read -r -a WANTED <<< "$AGENTS"
    for agent in "${WANTED[@]}"; do
        agent="$(echo "$agent" | tr -d '[:space:]')"
        [ -n "$agent" ] || continue
        case " $IN_BACKUP " in
            *" $agent "*) SELECTED="$SELECTED $agent" ;;
            *) echo "      ⚠️ $(agent_label "$agent") is not in this backup: left as it is" ;;
        esac
    done
fi
if [ -z "$SELECTED" ]; then
    echo "❌ None of the chosen agents is in this backup. Nothing was changed."
    exit 1
fi

# links that lead out of the folder are dropped: writing to one later would change a file elsewhere (.bashrc, ...)
drop_outside_links() {
    local src="$1" dest="$2" link target
    if [ -L "$src" ]; then
        rm -f "$src"
        echo "      ⚠️ Left out ~/${dest#"$HOME_DIR"/}: it is a link"
        return
    fi
    [ -d "$src" ] || return 0
    find "$src" -type l 2>/dev/null | while IFS= read -r link; do
        target=$(readlink -m "$link" 2>/dev/null || true)
        case "$target" in
            "$src"|"$src"/*|"$dest"|"$dest"/*) ;;
            *) rm -f "$link"; echo "      ⚠️ Left out a link that leads outside ~/${dest#"$HOME_DIR"/}: ${link#"$src"/}" ;;
        esac
    done
}

# 4. Put each folder in place; the current one is kept as <folder>.bak.<time>
echo "[4/5] Restoring..."
KEPT=()
RESTORED_LABELS=""
for agent in $SELECTED; do
    echo "      $(agent_label "$agent"):"
    while IFS= read -r p; do
        [ -n "$p" ] || continue
        src="$STAGE_DIR/$p"
        dest="$HOME_DIR/$p"
        [ -e "$src" ] || [ -L "$src" ] || continue
        drop_outside_links "$src" "$dest"
        [ -e "$src" ] || continue
        bak=""
        if [ -e "$dest" ] || [ -L "$dest" ]; then
            bak="${dest}.bak.${TIMESTAMP}"
            rm -rf "$bak"
            mv "$dest" "$bak"
        fi
        mkdir -p "$(dirname "$dest")"
        if mv "$src" "$dest"; then
            echo "        ✅ ~/$p"
            [ -n "$bak" ] && KEPT+=("~/${bak#"$HOME_DIR"/}")
        else
            echo "        ❌ ~/$p could not be put in place: the previous one is back"
            rm -rf "$dest"
            [ -n "$bak" ] && mv "$bak" "$dest"
        fi
    done <<< "$(agent_paths "$agent")"
    RESTORED_LABELS="${RESTORED_LABELS:+$RESTORED_LABELS, }$(agent_label "$agent")"
done

# 5. Sign-ins and settings readable only by the app
echo "[5/5] Securing file permissions..."
for d in .gemini .claude .codex .local/share/opencode .config/opencode .antigem_bridge/opencode .dsh .kiro; do
    [ -d "$HOME_DIR/$d" ] && chmod 700 "$HOME_DIR/$d" 2>/dev/null || true
done
chmod -R go-rwx "$HOME_DIR/.gemini/antigravity-cli" "$HOME_DIR/.gemini/antigravity" "$HOME_DIR/.gemini/config" 2>/dev/null || true
chmod 600 "$HOME_DIR"/.gemini/*token* "$HOME_DIR/.gemini/installation_id" "$HOME_DIR/.claude.json" \
    "$HOME_DIR/.claude/.credentials.json" "$HOME_DIR/.codex/auth.json" "$HOME_DIR/.local/share/opencode/auth.json" \
    "$HOME_DIR/.local/share/opencode/mcp-auth.json" "$HOME_DIR/.local/share/dsh/config.json" "$HOME_DIR/.dsh/.credentials.yaml" 2>/dev/null || true
chmod -R go-rwx "$HOME_DIR/.kiro" 2>/dev/null || true

count() { find "$1" -name "$2" 2>/dev/null | wc -l | tr -d ' '; }
echo "================================================"
echo "🎉 Restored: $RESTORED_LABELS"
for agent in $SELECTED; do
    case "$agent" in
        agy)
            n=0
            if [ -d "$HOME_DIR/.gemini/antigravity-cli/conversations" ]; then n=$(count "$HOME_DIR/.gemini/antigravity-cli/conversations" "*.db")
            elif [ -d "$HOME_DIR/.gemini/antigravity/conversations" ]; then n=$(count "$HOME_DIR/.gemini/antigravity/conversations" "*.db"); fi
            echo "   • Antigravity (AGY): $n conversations" ;;
        claude) echo "   • Claude Code: $(count "$HOME_DIR/.claude/projects" "*.jsonl") chat transcripts" ;;
        codex) echo "   • Codex: $(count "$HOME_DIR/.codex/sessions" "*.jsonl") sessions" ;;
        opencode) [ -f "$HOME_DIR/.local/share/opencode/opencode.db" ] && echo "   • OpenCode: chat database restored" || echo "   • OpenCode: restored" ;;
        dsh) echo "   • DeepSeek Harness: $(count "$HOME_DIR/.dsh/sessions" "session.v4.jsonl.zstd") chats (install dsh again in Settings if it is missing)" ;;
        kiro) echo "   • Kiro: $(count "$HOME_DIR/.kiro/sessions/cli" "*.json") chats (install or sign in again in Settings if needed)" ;;
    esac
done
if [ ${#KEPT[@]} -gt 0 ]; then
    echo "ℹ️  Your previous data is kept (delete it when you no longer need it):"
    for k in "${KEPT[@]}"; do echo "      $k"; done
fi
echo "Start the server again to see the restored chats."
echo "================================================"
