#!/bin/zsh
set -eu
export PATH="$HOME/.t3/bin:/opt/homebrew/bin:/usr/bin:/bin:/usr/sbin:/sbin:$PATH"
port="${T3_POCKET_PORT:-3773}"
check_only=0
lang="${T3_POCKET_LANG:-}"

while [[ $# -gt 0 ]]; do
  case "$1" in
    --check) check_only=1; shift ;;
    --lang) lang="${2:-}"; shift 2 ;;
    --lang=*) lang="${1#--lang=}"; shift ;;
    *) shift ;;
  esac
done

if [[ -z "$lang" ]]; then
  locale_hint="${LC_ALL:-${LC_MESSAGES:-${LANG:-}}}"
  if [[ -z "$locale_hint" ]] && command -v defaults >/dev/null 2>&1; then
    locale_hint="$(defaults read -g AppleLocale 2>/dev/null || true)"
  fi
  case "$locale_hint" in
    zh*|ZH*) lang="zh" ;;
    *) lang="en" ;;
  esac
fi

is_zh=0
case "$lang" in
  zh*|ZH*) is_zh=1 ;;
esac

msg() {
  if [[ $is_zh -eq 1 ]]; then print -r -- "$1"; else print -r -- "$2"; fi
}
err() {
  if [[ $is_zh -eq 1 ]]; then print -u2 -r -- "$1"; else print -u2 -r -- "$2"; fi
}

if ! command -v t3 >/dev/null; then
  err "未找到 t3，请先安装 T3 Code 的命令行工具。" "t3 CLI not found. Please install the T3 Code CLI first."
  exit 1
fi
env_path="/.well-known/t3/environment"
probe() {
  /usr/bin/curl -fsS --noproxy '*' --connect-timeout 2 --max-time 4 "$1$env_path" |
    /usr/bin/plutil -extract environmentId raw -o - -
}
if ! instance="$(probe "http://127.0.0.1:$port" 2>/dev/null)"; then
  err "未能连接本机 T3 Code。请启动电脑上的 T3 Code，确认服务端口为 $port。" \
      "Cannot reach local T3 Code. Start T3 Code on this computer and verify port $port."
  exit 1
fi

# T3's connector publishes the ingress on its loopback metrics listener.
# Discover only this user's bundled connector, and check the origin + environment.
connect_address() {
  local line exe='' listener config service domain
  while IFS= read -r line; do
    case "$line" in
      p*) exe="$(/bin/ps -p "${line#p}" -o comm= 2>/dev/null || true)" ;;
      n127.0.0.1:*)
        [[ "$exe" == "$HOME"/.t3/tools/cloudflared/*/cloudflared ]] || continue
        listener="${line#n}"
        config="$(/usr/bin/curl --noproxy '*' -fsS --max-time 2 "http://$listener/config")" || continue
        service="$(/usr/bin/plutil -extract config.ingress.0.service raw -o - - <<< "$config")" || continue
        [[ "$service" == "http://127.0.0.1:$port" || "$service" == "http://localhost:$port" ]] || continue
        domain="$(/usr/bin/plutil -extract config.ingress.0.hostname raw -o - - <<< "$config")" || continue
        [[ "$domain" =~ '^[a-z0-9-]+\.t3coderelay\.com$' ]] || continue
        if [[ "$(probe "https://$domain" || true)" == "$instance" ]]; then
          print -r -- "https://$domain"
          return 0
        fi
        ;;
    esac
  done < <(/usr/sbin/lsof -nP -a -u "$USER" -c cloudflared -iTCP -sTCP:LISTEN -Fpn)
}
public="$(connect_address 2>/dev/null || true)"
address=''
for device in en0 en1 en2 en3 en4 en5 en6 en7 en8; do
  ip="$(/usr/sbin/ipconfig getifaddr "$device" 2>/dev/null || true)"
  case "$ip" in
    192.168.*|10.*|172.1[6-9].*|172.2[0-9].*|172.3[01].*) ;;
    *) continue ;;
  esac
  if [[ "$(probe "http://$ip:$port" 2>/dev/null || true)" == "$instance" ]]; then
    address="$ip:$port"
    break
  fi
done
if [[ -z "$address" && -z "$public" ]]; then
  err "没有找到能连到本机的地址。请检查 T3 Connect、局域网设置和防火墙。" \
      "No reachable address found for this computer. Check T3 Connect, LAN settings, and firewall."
  exit 1
fi
msg "T3 Pocket   ·   在手机的电脑地址栏填入以下一个地址" \
    "T3 Pocket   ·   Enter one of the following addresses in the app"
if [[ -n "$public" ]]; then
  msg "公网 / 4G    $public" "Public / 4G    $public"
else
  msg "未能核实公网入口，仅显示局域网地址。" \
      "Could not verify public tunnel; showing LAN address only."
fi
if [[ -n "$address" ]]; then
  msg "同一可信 Wi-Fi    $address" "Same trusted Wi-Fi    $address"
fi
if [[ $check_only -eq 1 ]]; then exit 0; fi
code="$(t3 auth pairing create --label 'T3 Pocket' --ttl 5m --scope orchestration:read \
    --scope orchestration:operate --json | /usr/bin/plutil -extract credential raw -o - -)"
msg "一次性配对码      $code" "One-time code     $code"
msg "5 分钟内有效。请勿转发。" "Valid for 5 minutes. Do not share."
unset code
if [[ -t 0 ]]; then
  if [[ $is_zh -eq 1 ]]; then
    read -r '?按回车清屏并退出。'
  else
    read -r '?Press Enter to clear screen and exit.'
  fi
  /usr/bin/clear
fi
