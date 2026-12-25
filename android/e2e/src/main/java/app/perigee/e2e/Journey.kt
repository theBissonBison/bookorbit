package app.perigee.e2e

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assume
import org.junit.Before
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runners.MethodSorters

/** What people do most, for tools/profile.sh. It checks nothing. */
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class Journey {
    @Before fun asked() = Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("journey") == "yes")

    @Test fun a_signIn() { ReadyTest.started("Harbour Lights", 30.0); ReadyTest.heard("The Lighthouse Atlas"); Phone.stop(); Phone.open(clear = true); Base.home(); Thread.sleep(15_000) }
    @Test fun b_start() { repeat(3) { Phone.stop(); Phone.open(); Base.home(); Thread.sleep(2500) } }
    @Test fun c_mainScreens() {
        Phone.stop(); Phone.open(); Base.home(); Thread.sleep(1500); repeat(3) { Phone.down() }; repeat(3) { Phone.up() }
        for (t in listOf("Library", "Downloads", "Search", "More")) { Base.tab(t); Thread.sleep(700); Phone.down(); Phone.up() }
        Base.openPage("Harbour Lights"); Phone.down(); Phone.down(); Phone.up(); Phone.up(); (Phone.find("Continue reading", 2.0) ?: Phone.need("Read")).let { Phone.tapAt(it.box.centerX(), it.box.centerY()) }; Phone.need("Close book", 30.0); Thread.sleep(2500)
        Base.hide(); repeat(3) { Base.forward(); Thread.sleep(500) }; Base.show(); Phone.tap("Reading options"); Thread.sleep(600); Phone.tap("Close options"); Phone.tap("Close book"); Thread.sleep(700)
        Base.openPage("The Lighthouse Atlas"); (Phone.find("Continue listening", 2.0) ?: Phone.need("Listen")).let { Phone.tapAt(it.box.centerX(), it.box.centerY()) }; Phone.need("player-time", 20.0); Thread.sleep(2500); Phone.tap("Pause"); Phone.tap("Shrink player"); Thread.sleep(600)
    }
}
