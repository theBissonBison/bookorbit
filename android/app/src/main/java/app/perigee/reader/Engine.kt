package app.perigee.reader

/**
 * Small corrections to the page engine of the web client, made while it is handed to the reading page. The web client's
 * own files stay as they are, so both keep the same engine and the same places in a book.
 *
 * In the original, a chapter that is interrupted or slow while it loads leaves the engine locked, and no page turns any
 * more. Two jumps at once can also skip a chapter or end at the wrong one.
 */
object Engine {
    private class Fix(val from: String, val to: String)

    private val paginator = listOf(
        // A page turn always gives the lock back, also when the chapter fails to load. A turn asked for while one loads comes after it.
        Fix("    if (this.#locked) return\n    this.#locked = true\n    const prev = dir === -1\n", "    if (this.#locked || this.#loading) { this.#wish = [dir, distance]; return }\n    this.#locked = true\n    try {\n    const prev = dir === -1\n"),
        Fix("await wait(100)\n    this.#locked = false\n", "await wait(100)\n    } finally { this.#locked = false; this.#grant() }\n"),
        // Jumps run one after another, and only the last one asked for counts.
        Fix("  async #goTo({ index, anchor, select }) {\n", "  #ticket = 0\n  #loading = 0\n  #wish = null\n  #grant() {\n    const wish = this.#wish\n    if (!wish || this.#locked || this.#loading) return\n    this.#wish = null\n    this.#turnPage(...wish).catch(() => {})\n  }\n  #last = Promise.resolve()\n  async #goTo(target) {\n    const ticket = ++this.#ticket, before = this.#last\n    let done\n    this.#last = new Promise((f) => (done = f))\n    this.#loading++\n    try {\n      await before\n      if (ticket === this.#ticket) await this.#jump(target)\n    } finally {\n      this.#loading--\n      done()\n      this.#grant()\n    }\n  }\n  async #jump({ index, anchor, select }) {\n"),
        Fix("  async goTo(target) {\n    if (this.#locked) return\n", "  async goTo(target) {\n    this.#wish = null\n    if (this.#locked) return\n"),
        // Letting go after a swipe must not move a chapter further while a turn is under way.
        Fix("      if (dir)\n        return this.#goTo({\n", "      if (dir && !this.#locked && !this.#loading)\n        return this.#goTo({\n"),
    )

    fun fixes(path: String): Boolean = path.endsWith("foliate/paginator.js")

    /** The corrected engine, or null when the original has changed and the corrections no longer fit. */
    fun fix(source: String): String? = paginator.fold(source as String?) { s, f -> s?.takeIf { it.split(f.from).size == 2 }?.replace(f.from, f.to) }
}
