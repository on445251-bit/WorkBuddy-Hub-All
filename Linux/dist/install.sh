#!/bin/sh
# Installs into the user's own directories, with no sudo and nothing outside
# $HOME: this is a per-user tool that holds a personal credential.
set -eu

PREFIX="${PREFIX:-$HOME/.local/opt/workbuddy-hub}"
BIN_DIR="${BIN_DIR:-$HOME/.local/bin}"
HERE=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)

mkdir -p "$PREFIX" "$BIN_DIR"
cp "$HERE/wbhub.jar" "$PREFIX/"
cp "$HERE/wbhub" "$PREFIX/"
chmod +x "$PREFIX/wbhub"
ln -sf "$PREFIX/wbhub" "$BIN_DIR/wbhub"

echo "已安装到 $PREFIX"
echo "命令:  $BIN_DIR/wbhub"

case ":$PATH:" in
  *":$BIN_DIR:"*) ;;
  *) echo "提示: $BIN_DIR 不在 PATH 里，把这一行加进 ~/.profile:"
     echo "  export PATH=\"\$HOME/.local/bin:\$PATH\"" ;;
esac

if [ "${1:-}" = "--service" ]; then
  UNIT_DIR="$HOME/.config/systemd/user"
  mkdir -p "$UNIT_DIR"
  sed "s|__APP__|$PREFIX/wbhub|" "$HERE/workbuddy-hub.service" > "$UNIT_DIR/workbuddy-hub.service"
  systemctl --user daemon-reload
  systemctl --user enable --now workbuddy-hub.service
  echo "已启用用户服务: systemctl --user status workbuddy-hub"
  echo "让它在你未登录时也运行: sudo loginctl enable-linger $USER"
else
  echo
  echo "想让它常驻，再跑一次并加上 --service："
  echo "  $HERE/install.sh --service"
fi
