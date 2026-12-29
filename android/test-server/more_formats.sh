#!/bin/sh
# Adds a cb7 and a djvu, for FormatsTest. The server's image has the tools for both. Run after make_books.py, then let the server scan the library:
#   docker run --rm --entrypoint sh -u 1000:1000 -v <books folder>:/books -v "$PWD:/t:ro" <server image> /t/more_formats.sh
# An azw3 cannot be made here: put any book of that kind into the library.
set -e
cd "$(mktemp -d)"; export HERE="$PWD"; mkdir -p p "/books/library/Lena Park/Moon Patrol 3" "/books/library/Ada Quill/Old Maps"
cp "/books/library/Lena Park/Moon Patrol 2/Moon Patrol 2.cbz" a.zip
node -e '
const fs = require("fs");
require("/app/node_modules/7z-wasm")({ print: () => {} }).then((z) => {
  z.FS.mkdir("/h"); z.FS.mount(z.NODEFS, { root: process.env.HERE }, "/h");
  z.FS.chdir("/h"); z.callMain(["x", "-op", "a.zip"]);
  z.FS.chdir("/h/p"); z.callMain(["a", "-t7z", "/h/m.cb7", ...fs.readdirSync("p")]);
})'
for f in p/*.jpg; do c44 -dpi 150 "$f" "${f%.jpg}.djvu"; done
djvm -c maps.djvu p/*.djvu
cp m.cb7 "/books/library/Lena Park/Moon Patrol 3/Moon Patrol 3.cb7"; cp maps.djvu "/books/library/Ada Quill/Old Maps/Old Maps.djvu"
echo "added a cb7 and a djvu"
