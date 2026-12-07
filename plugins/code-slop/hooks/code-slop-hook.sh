#!/bin/sh
# Hook of Claude Code, Codex, and pi at the start of a turn, before and after a tool call, and at the end of a turn. It
# passes the event on stdin to `code-slop hook`, which records HEAD and the configuration of HEAD at the start of a
# turn. It checks a new commit, an edited file, the edited tests, or a text that a tool call is about to post. It exits
# with the code of the command: 2 with the violations for the agent, 1 when a check failed, and 0 otherwise. Where the
# turn requires review records, it passes the start, each message, and the end of each subagent, which the CLI records
# as the witness of a review (ADR 016 of code-slop). With
# --session, it runs the parts of a session instead, which are the briefs and reports of subagents and the replies, and
# only where the configuration of the turn switches one on. It skips the events that no check needs without starting the
# JVM. The runner code-slop.sh next to it finds Java and the jar that the mise configuration pins, also without mise on
# the PATH. When they are missing or stale, it exits 1 with a note, which the client shows. docs/design.md of code-slop
# describes the events.
event=$(cat)
runner=$(dirname "$0")/code-slop.sh

# Names the runner that the launcher needs and exits 1, as the runner does when the check cannot run.
missing() {
    printf 'code-slop: %s\n' "the runner $runner is missing, so the checks did not run. Run code-slop vendor." >&2
    exit 1
}
configs='code-slop.toml .code-slop.toml config/code-slop.toml .claude/code-slop/code-slop.toml'

# The record of the session of the event in the common Git directory $1, which the CLI writes at each prompt of the
# user. Its field checks lists the parts that the configuration of HEAD switched on at the start of the turn.
record() {
    id=$(printf '%s' "$event" | sed -n -E 's/.*"session_id" *: *"([^"\\]*)".*/\1/p' | head -n 1)
    name=$(printf '%s' "$id" | tr -c 'A-Za-z0-9_-' '_' | cut -c 1-80)
    printf '%s/code-slop/session-%s.json\n' "$1" "${name:-default}"
}

# Whether the configuration file of the commit $3, HEAD by default, in the repository $1 passes the awk program $2. It
# is the first of $configs that the commit holds as a file, as the CLI reads it. A link passes, since the CLI follows
# it, and a submodule or a directory at the path counts as no file. The launcher reads no configuration of the working
# tree, which the agent may have changed in the turn.
committed() {
    listed=$(git -C "$1" ls-tree --full-tree "${3:-HEAD}" -- $configs 2>/dev/null) || return 1
    for config in $configs; do
        entry=$(printf '%s\n' "$listed" | grep -F "$(printf '\t')$config" | head -n 1)
        case $entry in
            "120000 blob "*) return 0 ;;
            *" blob "*) ;;
            *) continue ;;
        esac
        git -C "$1" show "${3:-HEAD}:$config" 2>/dev/null | awk "$2"
        return
    done
    return 1
}

# A key of the table [session] that is true, also as a dotted key or in an inline table, as the CLI reads it.
session='/^[[:space:]]*\[/ { table = ($0 ~ /^[[:space:]]*\[[[:space:]]*"?session"?[[:space:]]*\][[:space:]]*(#.*)?$/) }
    table && /^[[:space:]]*"?(briefs|reports|replies)"?[[:space:]]*=[[:space:]]*true/ { on = 1 }
    /^[[:space:]]*"?session"?[[:space:]]*\.[[:space:]]*"?(briefs|reports|replies)"?[[:space:]]*=[[:space:]]*true/ { on = 1 }
    /^[[:space:]]*"?session"?[[:space:]]*=[[:space:]]*\{.*(briefs|reports|replies)"?[[:space:]]*=[[:space:]]*true/ { on = 1 }
    END { exit !on }'

# A table [review] with required = true, also as a dotted key or in an inline table, as the CLI reads it.
review='/^[[:space:]]*\[/ { table = ($0 ~ /^[[:space:]]*\[[[:space:]]*"?review"?[[:space:]]*\][[:space:]]*(#.*)?$/) }
    table && /^[[:space:]]*"?required"?[[:space:]]*=[[:space:]]*true/ { on = 1 }
    /^[[:space:]]*"?review"?[[:space:]]*\.[[:space:]]*"?required"?[[:space:]]*=[[:space:]]*true/ { on = 1 }
    /^[[:space:]]*"?review"?[[:space:]]*=[[:space:]]*\{.*required"?[[:space:]]*=[[:space:]]*true/ { on = 1 }
    END { exit !on }'

# Whether the turn records the subagents of a review. The record of the session lists the part review, which the CLI
# writes at each prompt from the configuration of HEAD. Without a record, HEAD decides.
witness() {
    common=$(git -C "$(dirname "$0")" rev-parse --path-format=absolute --git-common-dir 2>/dev/null) || return 1
    record=$(record "$common")
    if grep -q '"checks":' "$record" 2>/dev/null; then
        grep -E -q '"checks":\[[^]]*"review"' "$record"
    else
        committed "$(dirname "$0")" "$review"
    fi
}

# Whether the guard of a push applies (ADR 016 of code-slop): the turn or the upstream commit of the branch requires
# review records. A commit of the agent thus cannot turn the guard off.
guarded() {
    witness && return 0
    upstream=$(git -C "$(dirname "$0")" rev-parse -q --verify '@{upstream}' 2>/dev/null) || return 1
    committed "$(dirname "$0")" "$review" "$upstream"
}

# Refuses the tool call with the reason $1, as the CLI refuses a text, and exits 0. Claude Code, Codex, and the pi
# extension read the refusal in this form. The reason holds no quote and no backslash.
deny() {
    printf '{"hookSpecificOutput":{"hookEventName":"PreToolUse","permissionDecision":"deny",'
    printf '"permissionDecisionReason":"code-slop: %s"}}\n' "$1"
    exit 0
}

# Gives the tool call to the user with the reason $1, and exits 0. Codex cannot ask, so the hook refuses the call there
# and names the terminal. The reason holds no quote and no backslash.
ask() {
    if printf '%s' "$event" | grep -q '"turn_id"'; then
        deny "$1 Codex cannot ask the user, so code-slop refused the call. Ask the user to run it in a terminal."
    fi
    printf '{"hookSpecificOutput":{"hookEventName":"PreToolUse","permissionDecision":"ask",'
    printf '"permissionDecisionReason":"code-slop: %s"}}\n' "$1"
    exit 0
}

# The directory of the Git hooks that the configuration of HEAD names in [hook] git-hooks-path, .githooks by default.
hookspath() {
    path=$(committed "$(dirname "$0")" '/^[[:space:]]*\[/ { table = ($0 ~ /^[[:space:]]*\[[[:space:]]*"?hook"?[[:space:]]*\]/) }
        table && /^[[:space:]]*"?git-hooks-path"?[[:space:]]*=/ { sub(/^[^=]*=[[:space:]]*"/, ""); sub(/".*$/, ""); print }')
    printf '%s\n' "${path:-.githooks}"
}

# The path $1 with the real path of its deepest existing directory, relative to the directory $2 when it is relative,
# and without . and .., also in the part that does not exist.
canonical() {
    case $1 in /*) path=$1 ;; *) path=$2/$1 ;; esac
    path=$(printf '%s\n' "$path" | awk -F / '{
        k = 0
        for (i = 1; i <= NF; i++) {
            if ($i == "" || $i == ".") continue
            if ($i == "..") { if (k > 0) k--; continue }
            part[++k] = $i
        }
        out = ""; for (i = 1; i <= k; i++) out = out "/" part[i]
        print (out == "" ? "/" : out) }')
    rest=
    while [ ! -d "$path" ]; do
        rest=/${path##*/}$rest
        path=${path%/*}
        [ -n "$path" ] || path=/
    done
    printf '%s%s\n' "$(cd -P "$path" 2>/dev/null && pwd -P)" "$rest"
}

# The working directory of the event.
eventdir() {
    printf '%s' "$event" | grep -o -E '"cwd" *: *"[^"\\]*"' | head -n 1 | sed -E 's/^"cwd" *: *"(.*)"$/\1/'
}

# The simple commands of the shell command of the event, one on each line, without the quotes and the backslashes of
# the shell. A redirection to another file descriptor, such as 2>&1, is left out. A newline, ;, &, |, a parenthesis,
# and a backtick end a command. The text of each script file that a command runs follows, so that the guard reads it as
# well. Such a file is a regular file relative to the working directory of the event. It is the file operand of sh,
# bash, zsh, dash, or ksh after their options and after - or --, or the file of --rcfile or --init-file. Without a file
# operand or with -s, it is the standard input of such a shell. An option with o or O takes the next word. The string
# of -c and the words of a here-string to such a shell are a command of their own. A file is also the word after source
# or a dot, and a first word with a slash that is no binary program.
segments() {
    line=$(printf '%s' "$event" | grep -o -E "$command" | head -n 1 | sed -E -e 's/^"command" *: *"//' \
        -e 's/\\[\\"]//g' -e 's/\\n/;/g' -e 's/\\[rt]/ /g' -e "s/[\$]'//g" -e "s/'//g" -e 's/[0-9]*>&[0-9-]*//g')
    printf '%s\n' "$line" | tr ';&|()`' '\n\n\n\n\n\n'
    dir=$(eventdir)
    printf '%s\n' "$line" | tr ';&|()`' '\n\n\n\n\n\n' | awk '
        function follow(a, k, i,    string, stdin, words) {
            while (i <= k && a[i] ~ /^[A-Za-z_][A-Za-z0-9_]*=/) i++
            if (i > k) return
            if (a[i] ~ /(^|\/)(sh|bash|zsh|dash|ksh)$/) {
                for (i++; i <= k && a[i] ~ /^[-+]./ && a[i] != "--"; i++) {
                    if (a[i] ~ /^-[^-]*c/) string = 1
                    if (a[i] ~ /^-[^-]*s/) stdin = 1
                    if (a[i] ~ /^--(rcfile|init-file)$/ && i < k) print "read " a[i + 1]
                    if (a[i] ~ /^([-+][^-]*[oO]|--rcfile|--init-file)/) i++
                }
                if (i <= k && (a[i] == "--" || a[i] == "-")) i++
                if (string) follow(a, k, i)
                else if (i <= k && !stdin) print "read " a[i]
                else if (hm > 0) { words = hm; hm = 0; follow(h, words, 1) }
                else if (input != "") print "read " input
            } else if (a[i] == "source" || a[i] == ".") {
                if (i < k) print "read " a[i + 1]
            } else if (a[i] ~ /\//) print "run " a[i]
        }
        {
            n = split($0, w, /[[:space:]]+/); m = 0; hm = 0; input = ""
            for (j = 1; j <= n; j++) {
                if (w[j] == "") continue
                if (w[j] ~ /^[0-9]*<<</) {
                    rest = substr(w[j], index(w[j], "<<<") + 3)
                    if (rest != "") h[++hm] = rest
                    for (j++; j <= n; j++) if (w[j] != "") h[++hm] = w[j]
                } else if (w[j] ~ /^[0-9]*(<|<<|<>|>|>>)$/) {
                    if (w[j] ~ /^0?<$/ && j < n) input = w[j + 1]
                    j++
                } else if (w[j] ~ /^[0-9]*[<>]/) {
                    if (w[j] ~ /^0?<[^<>(]/) input = substr(w[j], index(w[j], "<") + 1)
                } else v[++m] = w[j]
            }
            follow(v, m, 1)
        }' |
        while IFS=' ' read -r kind file; do
            case $file in /*) ;; *) file=${dir:-.}/$file ;; esac
            [ -f "$file" ] && { [ "$kind" = read ] || ! binary "$file"; } &&
                sed -e "s/[\"']//g" -e 's/\\//g' -e 's/[0-9]*>&[0-9-]*//g' "$file" 2>/dev/null | tr '|&;()`' '\n\n\n\n\n\n'
        done
}

# Whether a shell runs the file $1 as a binary program, such as git-push in the directory of git --exec-path, and not
# as a script. The file does not start with #!, and, as bash decides, its first 80 bytes hold a null byte before the
# first line feed. A shell reads a file after sh, source, or a dot as a script whatever its bytes.
binary() {
    head -c 80 "$1" 2>/dev/null | od -A n -v -t x1 | awk '
        { for (i = 1; i <= NF; i++) bytes[++n] = $i }
        END {
            if (bytes[1] == "23" && bytes[2] == "21") exit 1
            for (i = 1; i <= n && bytes[i] != "0a"; i++) if (bytes[i] == "00") exit 0
            exit 1
        }'
}

# The refusals of the guard that need no JVM, for the simple commands of a shell command on stdin, which run in the
# directory $4 at first. It refuses a write of alias.*, core.hooksPath, an include, or the upstream of a branch in the
# configuration of Git, and a write of refs/remotes/. It also refuses a write below the directory code-slop of the Git
# directory, whose path is $1 or the real path $2, by the path of each word after the changes of the directory. A
# pattern or an expansion below the Git directory goes to the user, and so does an expansion in a command that removes
# or overwrites files. So do -c of a key that may run a command, --config-env, and a git command that runs another
# command. A write of
# core.hooksPath that names the directory $3 of the Git hooks turns the hooks on and passes. It prints the kind of the
# first refusal, or ask <kind> for a question. For each fetch from a remote whose URL the caller checks, it prints fetch
# <remote>, or fetch :all for the default or all remotes. For a branch that tracks a start point, it prints track
# <start point>. $5 lists the remotes with a URL, and a fetch from another name is a fetch from a path.
refusals() {
    awk -v common="$1" -v real="$2" -v hooks="$3" -v cwd="$4" -v home="$HOME" -v remotes=" $5 " '
        function plain(path) { sub(/^\.\//, "", path); sub(/\/+$/, "", path); return path }
        function keyed(word) {
            word = tolower(word)
            return word ~ /^(alias|include|includeif)\./ || word == "core.hookspath"
        }
        function upstreamed(word) {
            word = tolower(word)
            return word ~ /^branch\..*\.(remote|merge|pushremote)$/ || word == "remote.pushdefault"
        }
        function reader(name) {
            return name ~ /^(cat|ls|head|tail|less|more|grep|egrep|fgrep|rg|jq|wc|stat|file|diff|cmp|tree|du)$/ ||
                name ~ /^(sha256sum|shasum|md5|md5sum|realpath|readlink|basename|dirname|test|\[|echo|printf)$/ ||
                name ~ /^(true|cd|pushd|popd|pwd|find|sort|uniq|git)$/
        }
        function writer(name) { return name ~ /^(tee|sed|perl|python|python3|ruby|node|ed|ex|dd|install|cp|mv)$/ }
        function words(text,    raw, n, i) {
            n = split(text, raw, /[[:space:]]+/); m = 0
            for (i = 1; i <= n; i++) if (raw[i] != "") w[++m] = raw[i]
        }
        function normal(path,    parts, n, i, k, out, r) {
            n = split(path, parts, "/"); k = 0
            for (i = 1; i <= n; i++) {
                if (parts[i] == "" || parts[i] == ".") continue
                if (parts[i] == "..") { if (k > 0) k--; continue }
                out[++k] = parts[i]
            }
            r = ""
            for (i = 1; i <= k; i++) r = r "/" out[i]
            return r == "" ? "/" : r
        }
        function resolve(dir, word) {
            if (word ~ /^~/) word = home substr(word, 2)
            if (word !~ /^\//) { if (dir == "?") return "?"; word = dir "/" word }
            return normal(word)
        }
        function inside(path, root) { return path == root || index(path, root "/") == 1 }
        function below(path) { return inside(path, common) || inside(path, real) }
        function state(path) { return inside(path, common "/code-slop") || inside(path, real "/code-slop") }
        function above(path) { return inside(common "/code-slop", path) || inside(real "/code-slop", path) }
        function config(first,    read, write, k, j, p, enabling) {
            read = 0; write = 0; k = 0
            for (j = first; j <= m; j++) {
                if (w[j] ~ /^(--get|--get-all|--get-regexp|--get-urlmatch|-l|--list|get|list)$/) read = 1
                else if (w[j] ~ /^(set|unset|edit|rename-section|remove-section|-e|--edit|--add|--replace-all)$/) write = 1
                else if (w[j] ~ /^(--unset|--unset-all|--rename-section|--remove-section)$/) write = 1
                else if (w[j] ~ /^(-f|--file|--blob|--type|--default|--comment|--value)$/) j++
                else if (w[j] !~ /^-/) p[++k] = w[j]
            }
            if (!(write || k >= 2)) return ""
            if (upstreamed(p[1]) || (write && upstreamed(p[2]))) return "upstream"
            if (!keyed(p[1]) && !(write && keyed(p[2]))) return ""
            enabling = tolower(p[1]) == "core.hookspath" && k == 2 && plain(p[2]) == plain(hooks)
            return enabling ? "" : "config"
        }
        function runs(command, first,    j) {
            for (j = first; j <= m; j++) {
                if (command == "rebase" && w[j] ~ /^(-x|--exec)(=|$)/) return 1
                if (command == "difftool" && w[j] ~ /^(-x|--extcmd)(=|$)/) return 1
                if (command == "bisect" && w[j] == "run") return 1
                if (command == "submodule" && w[j] == "foreach") return 1
            }
            return 0
        }
        function tracks(first,    j, tracked) {
            tracked = 0; start = ""
            for (j = first; j <= m; j++) {
                if (w[j] ~ /^(-t|--track)(=|$)/ || w[j] ~ /^-[a-zA-Z]*t[a-zA-Z]*$/ && w[j] !~ /^--/) tracked = 1
                else if (w[j] ~ /^(-b|-B|-c|-C|--orphan)$/) j++
                else if (w[j] !~ /^-/) start = w[j]
            }
            return tracked
        }
        function branch(first,    j, remotes, deleting) {
            for (j = first; j <= m; j++) {
                if (w[j] ~ /^(-u|--set-upstream-to|--set-upstream|--unset-upstream)(=|$)/) return "upstream"
                if (w[j] ~ /^(-r|--remotes)$/ || w[j] ~ /^-[a-zA-Z]*r/) remotes = 1
                if (w[j] ~ /^(-d|-D|--delete)$/ || w[j] ~ /^-[a-zA-Z]*[dD]/) deleting = 1
            }
            return remotes && deleting ? "remotes" : ""
        }
        { all = all "\n" $0 }
        {
            segment = $0; lower = tolower(segment); words(segment)
            first = 1
            while (first <= m && w[first] ~ /^[A-Za-z_][A-Za-z0-9_]*=/) first++
            name = w[first]; sub(/.*\//, "", name)
            if (lower ~ /git_config_(key_[0-9]+|parameters)=[^[:space:]]*(alias\.|include|core\.hookspath)/ ||
                ((segment ~ />/ || writer(name)) && lower ~ /\[[[:space:]]*(alias|include)|hookspath[[:space:]]*=/)) {
                refused = "config"; exit
            }
            if (segment ~ />[[:space:]]*[^[:space:]]*(refs\/remotes\/|packed-refs)/) { refused = "remotes"; exit }
            git = 0; command = ""
            for (i = 1; i <= m; i++) {
                if (!git) { if (w[i] ~ /(^|\/)git$/) git = i; continue }
                if (w[i] ~ /^(-c|--config-env)$/ && tolower(w[i + 1]) ~ /^(alias\.|include|core\.hookspath)/) {
                    refused = "config"; exit
                }
                if (tolower(w[i]) ~ /^--config-env=(alias\.|include|core\.hookspath)/) { refused = "config"; exit }
                if (w[i] == "-c" && tolower(w[i + 1]) ~ /^(color\.|core\.quotepath(=|$)|log\.|advice\.|i18n\.|column\.)/) {
                    i++; continue
                }
                if (w[i] ~ /^(-c|--config-env)(=|$)/ || w[i] ~ /^-c./) { asked = "option"; exit }
                if (w[i] ~ /^(-C|--git-dir|--work-tree|--namespace)$/) { i++; continue }
                if (w[i] ~ /^-/) continue
                command = w[i]; break
            }
            if (runs(command, i + 1)) { asked = "runs"; exit }
            if ((command == "branch" || command == "switch" || command == "checkout") && tracks(i + 1)) {
                print "track " start
            }
            if (command == "config") { kind = config(i + 1); if (kind != "") { refused = kind; exit } }
            if (command == "branch") { kind = branch(i + 1); if (kind != "") { refused = kind; exit } }
            if (command == "update-ref" && (segment ~ /refs\/remotes\// || segment ~ /[[:space:]]--stdin/)) {
                refused = "remotes"; exit
            }
            if (command == "symbolic-ref" && segment ~ /refs\/remotes\//) { refused = "remotes"; exit }
            if (command == "remote" && (w[i + 1] == "add" || w[i + 1] == "set-url") &&
                w[m] ~ /^(\/|\.|~|file:)/) { refused = "remotes"; exit }
            if (command != "fetch" && command != "pull") next
            repository = ""; every = 0
            for (j = i + 1; j <= m; j++) {
                if (w[j] ~ /^(--all|--multiple)$/) every = 1
                else if (w[j] ~ /^(--upload-pack|-o|--server-option|--depth|-j|--jobs|--refmap|--negotiation-tip)$/) j++
                else if (w[j] !~ /^-/) { repository = w[j]; break }
            }
            # A source that is no configured remote with a URL is a path for Git, also as a plain name.
            unnamed = repository != "" && repository !~ /:/ && !index(remotes, " " repository " ")
            if ((repository ~ /^(\/|\.|~|file:)/ || unnamed) && segment ~ /refs\/remotes\//) { refused = "remotes"; exit }
            if (every || repository == "") print "fetch :all"
            else if (repository !~ /[\/:]/) print "fetch " repository
        }
        END {
            if (refused != "") { print refused; exit }
            if (asked != "") { print "ask " asked; exit }
            lower = tolower(all)
            named = lower ~ /git-(common-)?dir[^[:space:]]*\n\/code-slop|--git-path[[:space:]]+code-slop/
            count = split(all, lines, "\n"); dir = cwd; top = 0
            for (l = 1; l <= count; l++) {
                words(lines[l])
                first = 1
                while (first <= m && w[first] ~ /^[A-Za-z_][A-Za-z0-9_]*=/) first++
                if (first > m || w[first] ~ /^\/code-slop/ || w[first] == "$") continue
                name = w[first]; sub(/.*\//, "", name)
                if (name == "cd" || name == "pushd") {
                    target = w[first + 1]; if (target ~ /^-[LP]$/) target = w[first + 2]
                    if (name == "pushd") stack[++top] = dir
                    dir = target == "" ? home : (target ~ /[$*?[]/ || target ~ /^[+-]/) ? "?" : resolve(dir, target)
                    continue
                }
                if (name == "popd") { dir = top > 0 ? stack[top--] : "?"; continue }
                cli = name == "code-slop" || name == "code-slop.sh" || (name == "java" && lines[l] ~ /-jar/) ||
                    (name ~ /^(sh|bash|zsh|dash)$/ && w[first + 1] ~ /code-slop\.sh$/) ||
                    (name == "mise" && lines[l] ~ /[[:space:]]code-slop([[:space:]]|$)/)
                destroys = name == "find" && lines[l] ~ /-(delete|exec|execdir|ok|okdir|fprint|fls)/
                removes = name ~ /^(rm|rmdir|mv|unlink|truncate|shred|dd|ln|cp)$/ || destroys
                rest = lines[l]; gsub(/[0-9]*>[[:space:]]*\/dev\/null/, "", rest); sub(/[0-9]*>[[:space:]]*$/, "", rest)
                touches = (dir != "?" && state(dir)) || (named && !cli && !reader(name))
                maybe = dir == "?" && lines[l] ~ /code-slop/
                target = 0
                for (j = first + 1; j <= m; j++) {
                    word = w[j]; written = target || word ~ /^[0-9]*>/; target = word ~ /^[0-9]*>+$/
                    sub(/^[0-9]*>+/, "", word)
                    if (word == "" || word ~ /^-/) continue
                    if (word ~ /[$*?[]/) {
                        prefix = word; sub(/[$*?[].*$/, "", prefix); sub(/[^\/]*$/, "", prefix)
                        path = resolve(dir, prefix == "" ? "." : prefix)
                        if (path == "?" || below(path) || ((removes || written) && word ~ /[$]/)) maybe = 1
                        continue
                    }
                    path = resolve(dir, word)
                    if (path == "?") continue
                    if (state(path)) touches = 1
                    if (destroys && above(path) && lines[l] ~ /code-slop/) touches = 1
                }
                if (!touches && !maybe) continue
                if (cli || (reader(name) && rest !~ />/ && !destroys)) continue
                print touches ? "state" : "state?"; exit
            }
        }'
}

# Whether the URL $1 of a remote is a local path: an absolute or relative path, ~, or file:, and no host.
localurl() {
    case $1 in /* | .* | '~'* | file:*) return 0 ;; *:*) return 1 ;; *) return 0 ;; esac
}

# The guard of a push before a shell command (ADR 016 of code-slop). It refuses what the shell command and its script
# files show without the JVM. It sets push for the CLI when the command names a push, a plumbing command of a push, or
# an alias of git that can push.
guardshell() {
    texts=$(segments)
    printf '%s\n' "$texts" | grep -E -i -q \
        -e 'push|send-pack|alias|hookspath|include|update-ref|symbolic-ref|refs/remotes|packed-refs|fetch|pull|remote' \
        -e 'code-slop|review-record|maintainer|_SESSION_ID|CODEX_THREAD_ID|HOME=|GIT_|(^|[[:space:]/])(git|env|exec)([[:space:]]|$)' \
        -e 'branch|\.git|(^|[[:space:]])(cd|pushd)[[:space:]]' ||
        return 0
    guarded || return 0
    if printf '%s\n' "$texts" | grep -q -e 'review-record' && printf '%s\n' "$texts" | grep -q -e '--maintainer'; then
        deny "the acceptance of a finding without the confirmation of a verification pass needs the maintainer, who \
runs review-record --maintainer in a terminal outside the session of an agent. Ask the maintainer to run the command \
there, or fix the finding."
    fi
    sessions='(CLAUDE_CODE_SESSION_ID|CODEX_THREAD_ID|PI_SESSION_ID)'
    if printf '%s\n' "$texts" | grep -E -q \
        -e "(-u[[:space:]]*|--unset[=[:space:]]+|unset[[:space:]]+([^[:space:]]+[[:space:]]+)*)$sessions" \
        -e "$sessions=" \
        -e '(^|[[:space:]/])env[[:space:]]+(-[^[:space:]]*[[:space:]]+)*(-[a-zA-Z]*i[a-zA-Z]*|-|--ignore-environment)([[:space:]]|$)' \
        -e '(^|[[:space:]/])exec[[:space:]]+(-[^[:space:]]*[[:space:]]+)*-[a-zA-Z]*c[a-zA-Z]*([[:space:]]|$)'; then
        deny "the command changes CLAUDE_CODE_SESSION_ID, CODEX_THREAD_ID, or PI_SESSION_ID, by which code-slop \
review-record tells the session of an agent from a terminal. The maintainer runs an acceptance in a terminal outside the \
session."
    fi
    if printf '%s\n' "$texts" | grep -E -q '(^|[[:space:]])(HOME|XDG_CONFIG_HOME|GIT_CONFIG[A-Z0-9_]*|GIT_DIR|GIT_COMMON_DIR|GIT_EXEC_PATH)=' &&
        printf '%s\n' "$texts" | grep -E -q '(^|[[:space:]/])git([[:space:]]|$)'; then
        deny "the command sets HOME, XDG_CONFIG_HOME, or a variable of Git that changes the configuration that git \
reads, such as an alias or core.hooksPath, so that git could skip the hook pre-push. Run git without it."
    fi
    editors='GIT_EDITOR|GIT_SEQUENCE_EDITOR|EDITOR|VISUAL|GIT_PAGER|PAGER|GIT_EXTERNAL_DIFF|GIT_SSH|GIT_SSH_COMMAND|GIT_ASKPASS'
    if printf '%s\n' "$texts" | grep -E -q '(^|[[:space:]/])git([[:space:]]|$)' &&
        printf '%s\n' "$texts" | tr ' \t' '\n\n' | grep -E "^($editors)=" | grep -E -v -q "^($editors)=(true|:|cat)?\$"; then
        ask "the command sets a variable such as GIT_EDITOR, GIT_SEQUENCE_EDITOR, or GIT_SSH_COMMAND for git, which \
runs its value as a command that can push without the hook pre-push, which checks the review records of a push."
    fi
    common=$(git -C "$(dirname "$0")" rev-parse --path-format=absolute --git-common-dir 2>/dev/null)
    named=$(git -C "$(eventdir)" config --get-regexp '^remote\..*\.url$' 2>/dev/null | sed -E 's/^remote\.(.*)\.url .*$/\1/' | tr '\n' ' ')
    found=$(printf '%s\n' "$texts" | refusals "$common" "$(canonical "$common" /)" "$(hookspath)" "$(eventdir)" "$named")
    case $(printf '%s\n' "$found" | grep -E '^(config|upstream|remotes|state|state\?|ask .*)$' | head -n 1) in
    'ask option')
        ask "git has the option -c or --config-env, which can set a hook, an editor, or another command that pushes \
without the hook pre-push, which checks the review records of a push." ;;
    'ask runs')
        ask "the git command runs another command, such as rebase --exec, bisect run, difftool --extcmd, or \
submodule foreach, which can push without the hook pre-push, which checks the review records of a push." ;;
    config*)
        deny "the command writes alias.*, core.hooksPath, or an include of the configuration of Git, by which git \
could push without the hook pre-push, which checks the review records of the push. Ask the user to change the \
configuration in a terminal." ;;
    remotes*)
        deny "the command writes refs/remotes/ with update-ref, a fetch from a local path, or a remote with a local \
path. The guard reads the rules of a push from the upstream commit, and the reflogs of refs/remotes/ show each push. \
Ask the user to run it in a terminal." ;;
    upstream)
        deny "the command changes the upstream of a branch or the remote of a push, from which the guard reads the \
hook pre-push that checks the review records of a push. Ask the user to change it in a terminal." ;;
    state)
        deny "the command writes below the directory code-slop of the Git directory, which holds the review records \
and the records of the session. Only the CLI of code-slop writes there, such as code-slop review-record." ;;
    state?)
        ask "the command has a pattern, an expansion, or a directory below the Git directory that the guard cannot \
read, so it may write below the directory code-slop, which holds the review records. Only the CLI of code-slop \
writes there." ;;
    esac
    remotes=$(git -C "$(eventdir)" remote 2>/dev/null)
    for start in $(printf '%s\n' "$found" | sed -n 's/^track //p'); do
        tracked=
        for remote in $remotes; do
            case $start in "$remote"/* | refs/remotes/"$remote"/*) tracked=yes ;; esac
        done
        [ -n "$tracked" ] || deny "the command makes the branch $start, which is no branch of a remote, the upstream of a \
branch. The guard reads the hook pre-push from the upstream on a remote. Track a branch of a remote, such as origin/main."
    done
    if printf '%s\n' "$found" | grep -q -x 'track '; then
        deny "the command makes a branch track the current branch or another local branch. The guard reads the hook \
pre-push from the upstream on a remote. Track a branch of a remote, such as origin/main."
    fi
    for remote in $(printf '%s\n' "$found" | sed -n 's/^fetch //p'); do
        if [ "$remote" = :all ]; then
            urls=$(git -C "$(eventdir)" config --get-regexp '^remote\..*\.url$' 2>/dev/null | sed 's/^[^ ]* //')
        else
            urls=$(git -C "$(eventdir)" config --get "remote.$remote.url" 2>/dev/null)
        fi
        for url in $urls; do
            localurl "$url" && deny "the command fetches from a remote with the local path $url into refs/remotes/. \
The guard reads the rules of a push from the upstream commit, and the reflogs of refs/remotes/ show each push. Ask the \
user to run it in a terminal."
        done
    done
    printf '%s\n' "$texts" | grep -E -q '(^|[[:space:]/])(git-)?(push|send-pack|http-push)([[:space:]]|$)' && push=yes
    if [ -z "$push" ] && printf '%s\n' "$texts" | grep -E -q '(^|[[:space:]/])git([[:space:]]|$)'; then
        git -C "$(eventdir)" config --get-regexp '^alias\.' 2>/dev/null |
            grep -E -q '^[^ ]+ (!|.*(push|send-pack|http-push))' && push=yes
    fi
    return 0
}

# The state of the hooks of a push in the worktree $1, as the CLI writes it into the line of the worktree in the file
# guard. It names the directory in which Git looks for the hooks, and the hash of pre-push and code-slop-pre-push, or -
# for a missing hook.
hooksstate() {
    used=$(git -C "$1" rev-parse --path-format=absolute --git-path hooks 2>/dev/null)
    state=$used
    for name in pre-push code-slop-pre-push; do
        hash=-
        [ -f "$used/$name" ] && [ -x "$used/$name" ] && hash=$(git -C "$1" hash-object --no-filters -- "$used/$name" 2>/dev/null)
        state="$state|${hash:--}"
    done
    printf '%s\n' "$state"
}

# The text $1 as the state file of the guard holds it. As PushWatch of the CLI writes them, a backslash, a line feed, a
# carriage return, and a tab become \\, \n, \r, and \t.
escaped() {
    printf '%s\n' "$1" | sed -e 's/\\/\\\\/g' -e "s/$(printf '\r')/\\\\r/g" -e "s/$(printf '\t')/\\\\t/g" |
        awk '{ printf "%s%s", (NR > 1 ? "\\n" : ""), $0 }'
}

# The root of the worktree of the working directory of the event, as the CLI picks it. It is the root of the worktree of
# the launcher when that directory is outside the repository of the common Git directory $common.
eventroot() {
    dirs=$(git -C "$(eventdir)" rev-parse --path-format=absolute --show-toplevel --git-common-dir 2>/dev/null)
    if [ -n "$dirs" ] && [ "$(printf '%s\n' "$dirs" | sed -n 2p)" = "$common" ]; then
        printf '%s\n' "$dirs" | sed -n 1p
    else
        git -C "$(dirname "$0")" rev-parse --show-toplevel 2>/dev/null
    fi
}

# Whether the CLI checks what a shell command changed (ADR 016 of code-slop). It does when a reflog of refs/remotes/
# changed after the file guard, such as by a push. Where the guard applies, it also does when that file holds a note
# that no output has given the user yet. It also does when the hooks of the worktree of the event differ from there.
watched() {
    printf '%s' "$event" | grep -E -i -q '"tool_name" *: *"(bash|powershell)"' || return 1
    common=$(git -C "$(dirname "$0")" rev-parse --path-format=absolute --git-common-dir 2>/dev/null) || return 1
    state=$common/code-slop/guard
    # A push after the last check counts by the rules of its old commit, also where the turn requires no records.
    [ -f "$state" ] && [ -n "$(find "$common/logs/refs/remotes" -type f -newer "$state" 2>/dev/null | head -n 1)" ] &&
        return 0
    guarded || return 1
    [ -f "$state" ] || return 0
    tab=$(printf '\t')
    grep -q -E "^(note|change)$tab" "$state" && return 0
    worktree=$(eventroot)
    entry=hooks$tab$(escaped "$worktree")$tab
    [ "$(grep -F "$entry" "$state" | head -n 1)" = "$entry$(escaped "$(hooksstate "$worktree")")" ] || return 0
    [ -n "$(find "$common/logs/refs/remotes" -type f -newer "$state" 2>/dev/null | head -n 1)" ]
}

# The guard of an edit tool before the call (ADR 016 of code-slop). It refuses a write below the directory code-slop
# of the Git directory, by the path after the escapes of JSON, such as \u002e or \/. It also refuses a write of
# alias.*, core.hooksPath, or an include into a configuration file of Git.
guardedit() {
    paths=$(printf '%s' "$event" |
        grep -o -E -e '"(file_path|path|notebook_path)" *: *"@?([^"\\]|\\.)*"' -e '\*\*\* (Add File|Update File|Delete File|Move to): [^"\\]*' |
        sed -E -e 's/^"(file_path|path|notebook_path)" *: *"@?(.*)"$/\2/' -e 's/^\*\*\* [A-Za-z ]+: //' |
        awk '
            function hex(text,    i, value) {
                value = 0
                for (i = 1; i <= length(text); i++) value = value * 16 + index("0123456789abcdef", substr(tolower(text), i, 1)) - 1
                return value
            }
            {
                text = $0; out = ""
                while (match(text, /\\u00[0-7][0-9a-fA-F]/)) {
                    out = out substr(text, 1, RSTART - 1) sprintf("%c", hex(substr(text, RSTART + 4, 2)))
                    text = substr(text, RSTART + RLENGTH)
                }
                text = out text; gsub(/\\\//, "/", text); print text
            }')
    [ -n "$paths" ] || return 0
    guarded || return 0
    common=$(canonical "$(git -C "$(dirname "$0")" rev-parse --path-format=absolute --git-common-dir 2>/dev/null)" /)
    dir=$(eventdir)
    printf '%s\n' "$paths" | while IFS= read -r path; do
        target=$(canonical "$path" "${dir:-.}")
        case $target in
        "$common"/code-slop | "$common"/code-slop/*) exit 3 ;;
        "$common"/config | "$common"/config.worktree | "$common"/worktrees/*/config.worktree | */.gitconfig | \
            */.config/git/config | "${XDG_CONFIG_HOME:-$HOME/.config}"/git/config)
            printf '%s' "$event" | grep -E -i -q 'alias|hookspath|include' && exit 4 ;;
        esac
    done
    case $? in
    3) deny "the call writes below the directory code-slop of the Git directory, which holds the review records and \
the records of the session. Only the CLI of code-slop writes there, such as code-slop review-record." ;;
    4) deny "the call writes alias.*, core.hooksPath, or an include into a configuration file of Git, by which git \
could push without the hook pre-push. Ask the user to change the configuration in a terminal." ;;
    esac
    return 0
}

if [ "${1:-}" = --session ]; then
    # The plugin runs this launcher from its own directory, so the repository is the one of the project.
    paths=$(git -C "${CLAUDE_PROJECT_DIR:-.}" rev-parse --path-format=absolute --show-toplevel --git-common-dir \
        2>/dev/null) || exit 0
    root=$(printf '%s\n' "$paths" | sed -n 1p)
    printf '%s' "$event" | grep -E -q \
        -e '"hook_event_name" *: *"(Stop|SubagentStop|UserPromptSubmit)"' \
        -e '"tool_name" *: *"(Agent|SendMessage|SubagentHandback|steer_subagent|subagent)"' ||
        exit 0
    # The parts of the record hold for the turn. A prompt starts a turn, and without a record HEAD decides.
    record=$(record "$(printf '%s\n' "$paths" | sed -n 2p)")
    prompt=$(printf '%s' "$event" | grep -E '"hook_event_name" *: *"UserPromptSubmit"')
    if grep -q '"checks":' "$record" 2>/dev/null; then
        grep -E -q '"checks":\[[^]]*"(briefs|reports|replies)"' "$record" ||
            { [ -n "$prompt" ] && committed "$root" "$session"; } ||
            exit 0
    else
        committed "$root" "$session" || exit 0
    fi
    [ -f "$runner" ] || missing
    printf '%s' "$event" | CODE_SLOP_ROOT=$root sh "$runner" hook --root "$root" --session
    exit
fi

# Whether the event edits a file without an extension whose first line starts with #!, as a script does. The CLI finds
# the language of such a file by the interpreter of its shebang. A relative path is relative to the cwd of the event.
script() {
    dir=$(printf '%s' "$event" | grep -o -E '"cwd" *: *"[^"\\]*"' | head -n 1 | sed -E 's/^"cwd" *: *"(.*)"$/\1/')
    printf '%s' "$event" |
        grep -o -E -e '"(file_path|path)" *: *"@?[^"\\]*"' -e '\*\*\* (Add File|Update File|Move to): [^"\\]*' |
        sed -E -e 's/^"(file_path|path)" *: *"@?(.*)"$/\2/' -e 's/^\*\*\* [A-Za-z ]+: //' |
        {
            while IFS= read -r path; do
                case ${path##*/} in *.* | '') continue ;; esac
                case $path in /*) ;; *) path=${dir:-.}/$path ;; esac
                [ "$(head -c 2 "$path" 2>/dev/null)" = '#!' ] && exit 0
            done
            exit 1
        }
}

# The events that a check needs: the start and the end of a turn, and a shell command that names git and commit. An edit
# counts for a file with an extension or a file name of a language adapter of code-slop, of Markdown, or of the baseline
# (tsv). The configuration code-slop.toml, which names the path of the baseline, has the extension of TOML. A file name
# matches at the end of the path, so a longer name, such as xDockerfile, passes too. A patch of Codex that deletes such
# a file counts too. An edit of a script without an extension counts as well. Before a tool call, a shell command counts
# when it names a tool or an option that posts a text (gh, glab, merge_request. or pushOption of git push, the API of
# GitHub or GitLab) or the verb of a post after any name, such as $GH pr comment. Another tool counts where the turn
# switches [[hook.post-tools]] on. The command is read without the quotes and backslashes of the shell and with a space
# for each tab and newline, so that "gh", g\h, and gh\<newline> count as gh. The name of a shell tool matches in any
# case, as the CLI reads it in lowercase. grep reads the fields of the event in linear time, and skips the content of a
# file in tool_response, because JSON escapes the quotes in it. LauncherTest checks the lists of extensions and file
# names against the language adapters, and PostFormsTest the forms of the posts.
extensions='md|tsv|kt|kts|go|ts|tsx|mts|cts|js|jsx|mjs|cjs|swift|sh|bash|bats|py|lua|applescript|jq|awk|pl|pm|sed|service|socket|device|mount|automount|swap|target|path|timer|slice|scope|toml|yaml|yml|xml|plist|xsd|xsl|xslt|dockerfile|containerfile'
names='Dockerfile|Containerfile|shellcheckrc|newsyslog\.conf|newsyslog\.d/[^/"\\]*\.conf'
files='(\.('"$extensions"')|'"$names"')'
command='"command" *: *"([^"\\]|\\.)*'
push=
if printf '%s' "$event" | grep -E -q '"hook_event_name" *: *"PreToolUse"'; then
    if printf '%s' "$event" | grep -E -i -q '"tool_name" *: *"(bash|powershell)"'; then
        guardshell
        plain=$(printf '%s' "$event" | sed -E -e 's/\\[\\"]//g' -e 's/\\[nrt]/ /g' -e "s/[\$]'//g" -e "s/'//g")
        start='"command" *: *"([^"]*[^"A-Za-z0-9_.-])?'
        [ -n "$push" ] || printf '%s' "$plain" | grep -E -q \
            -e "$start"'(gh|glab)([^"A-Za-z0-9_-]|")' \
            -e '"command" *: *"[^"]*(merge_request\.|[Pp]ush[Oo]ption|api\.github\.com|/api/v[34]/|/api/graphql)' \
            -e '"command" *: *"[^"]*[[:space:]](pr|issue|mr)[[:space:]]+(create|edit|comment|review|close|reopen|update|note)' \
            -e '"command" *: *"[^"]*[[:space:]]api[[:space:]]' ||
            exit 0
    elif printf '%s' "$event" | grep -E -q '"tool_name" *: *"(Agent|SendMessage|SubagentHandback)"'; then
        witness || exit 0
    elif printf '%s' "$event" | grep -E -q '"tool_name" *: *"(steer_subagent|subagent)"'; then
        exit 0
    elif printf '%s' "$event" | grep -E -q '"tool_name" *: *"(Edit|Write|MultiEdit|NotebookEdit|edit|write|apply_patch)"'; then
        guardedit
        exit 0
    else
        # Another tool posts only as a tool of [[hook.post-tools]] in the configuration of the turn.
        common=$(git -C "$(dirname "$0")" rev-parse --path-format=absolute --git-common-dir 2>/dev/null) || exit 0
        record=$(record "$common")
        if grep -q '"checks":' "$record" 2>/dev/null; then
            grep -q '"post-tools"' "$record" || exit 0
        else
            committed "$(dirname "$0")" '/post-tools/ { on = 1 } END { exit !on }' || exit 0
        fi
    fi
elif printf '%s' "$event" | grep -E -q '"tool_name" *: *"Agent"'; then
    witness || exit 0
else
    printf '%s' "$event" | grep -E -i -q \
        -e '"hook_event_name" *: *"(Stop|SubagentStop|UserPromptSubmit)"' \
        -e "$command"'git([^"\\]|\\.)*commit' \
        -e '"(file_path|path)" *: *"([^"\\]|\\.)*'"$files"'"' \
        -e '\*\*\* (Add File|Update File|Delete File|Move to): ([^"\\]|\\[^n])*'"$files"'(\\n|")' ||
        script ||
        watched ||
        exit 0
fi

root=$(git -C "$(dirname "$0")" rev-parse --show-toplevel 2>/dev/null) || exit 0

[ -f "$runner" ] || missing
printf '%s' "$event" | sh "$runner" hook --root "$root"
