package app.perigee.e2e

import org.junit.Assume.assumeTrue
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runners.MethodSorters

/**
 * The app may only talk to the user's own server. The phone's firewall counts what the app sends: everything to the test
 * server on one line, everything to anywhere else on another. Needs a phone that allows root, as test phones do.
 */
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class TrafficTest : Base() {
    private fun root(c: String) = Phone.shell("su 0 $c")

    @Test fun nothingLeavesForAnywhereElse() {
        assumeTrue(root("id").contains("uid=0"))
        val uid = Phone.shell("dumpsys package ${Phone.app}").let { Regex("(?:userId|appId)=(\\d+)").find(it)!!.groupValues[1] }
        val host = java.net.URL(Server.address).host
        for (t in listOf("iptables", "ip6tables")) { root("$t -N TESTAPP"); root("$t -F TESTAPP"); root("$t -D OUTPUT -m owner --uid-owner $uid -j TESTAPP"); root("$t -I OUTPUT -m owner --uid-owner $uid -j TESTAPP") }
        root("iptables -A TESTAPP -d $host -j RETURN"); root("iptables -A TESTAPP -o lo -j RETURN"); root("iptables -A TESTAPP -j RETURN"); root("ip6tables -A TESTAPP -o lo -j RETURN"); root("ip6tables -A TESTAPP -j RETURN")
        try {
            Phone.stop(); Phone.open(); home(); for (t in listOf("Library", "Search", "Downloads", "You", "Home")) { tab(t); Thread.sleep(1200) }
            read("The Drowned Bell"); hide(); repeat(4) { forward(); Thread.sleep(400) }; show(); Phone.tap("Close book")
            openPage("Night Trains"); Base.sound(); Phone.need("player-time", 20.0); Thread.sleep(2500); Phone.tap("Pause"); Phone.tap("Shrink player")
            // The photo reader is a library that would report its use if it could.
            tab("Search"); Phone.tap("Scan a book"); allowCamera(); Phone.find("Cover", 4.0)?.let { Phone.tap("Cover"); Thread.sleep(1500); Phone.tap("shutter"); Thread.sleep(6000) }; Phone.tap("Close")
            // The server asks the catalogues, and hands on their covers. The phone asks nobody but the server.
            if (Server.versions) { tab("Downloads"); Phone.fill("Find a book or audiobook", "The Salt Road"); Phone.enter(); for (kind in listOf("Audiobook", "Ebook")) { Phone.tap(kind); Phone.gone("Asking the catalogues", 30.0); Thread.sleep(3000) } }
            else { tab("You"); Phone.reach("Book requests"); Phone.tap("Book requests"); Phone.tap("Title"); Phone.type("Dracula"); Phone.enter(); Thread.sleep(6000) }
            val four = root("iptables -nvxL TESTAPP").lines().filter { "RETURN" in it }.map { it.trim().split(Regex("\\s+"))[0].toLong() }; val six = root("ip6tables -nvxL TESTAPP").lines().filter { "RETURN" in it }.map { it.trim().split(Regex("\\s+"))[0].toLong() }
            check(four.size == 3 && four[0] > 20) { "The firewall did not count: $four" }
            check(four[2] == 0L && six[1] == 0L) { "${four[2] + six[1]} packets went to somewhere other than $host" }
        } finally { for (t in listOf("iptables", "ip6tables")) { root("$t -D OUTPUT -m owner --uid-owner $uid -j TESTAPP"); root("$t -F TESTAPP"); root("$t -X TESTAPP") } }
    }
}
