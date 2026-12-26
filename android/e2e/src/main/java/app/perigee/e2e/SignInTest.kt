package app.perigee.e2e

import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runners.MethodSorters

@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class SignInTest {
    private fun fresh() { Phone.online(true); Phone.open(clear = true); Phone.need("Server address", 40.0) }

    /** A key that is well formed but that no server ever gave out. */
    private fun made(body: String): String { var n = java.util.zip.CRC32().apply { update("bok_$body".toByteArray()) }.value; val d = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz"; val end = StringBuilder(); repeat(6) { end.append(d[(n % 62).toInt()]); n /= 62 }; return "bok_$body${end.reverse()}" }

    @Test fun a_wrongAddressIsExplained() {
        fresh(); Phone.fill("books.example.com", "http://10.0.2.2:3999"); Phone.tap("Continue")
        Phone.need("Can't reach the server", 40.0)
    }
    @Test fun a_plainHttpOnlyAtHome() {
        fresh(); Phone.fill("books.example.com", "http://example.com"); Phone.tap("Continue"); Phone.need("only allowed for an address inside your home", 20.0)
    }
    @Test fun b_somethingElseIsNotTakenForAServer() {
        fresh(); Phone.fill("books.example.com", "example.com"); Phone.enter()
        eventually("The app saying this is no BookOrbit server", 40) { Phone.has("not a BookOrbit server") || Phone.has("Can't reach") }
    }
    @Test fun c_aWrongKeyIsRefused() {
        fresh(); Phone.fill("books.example.com", Server.address); Phone.enter()
        Phone.fill("bok_…", "bok_short"); Phone.enter(); Phone.need("does not look like a key")
        Phone.tap("•"); Phone.type("bok_" + "x".repeat(49)); Phone.enter(); Phone.need("One of the characters", 5.0)
        Phone.tap("•"); Phone.type(made("x".repeat(43))); Phone.enter(); Phone.need("not valid", 15.0)
    }
    @Test fun d_theKeyAloneIsEnough() {
        fresh(); Base.signIn(); Phone.need("Home screen settings", 15.0); Base.noTrouble()
        Phone.stop(); Phone.open(); Phone.need("Downloads", 20.0); check(!Phone.has("Server address")) { "The app forgot the key" }
    }
    @Test fun e_signingOutAsksFirst() {
        Phone.stop(); Phone.open(); Base.home(); Base.tab("More"); Phone.tap("@"); Phone.reach("Sign out"); Phone.tap("Sign out"); Phone.need("Sign out?")
        Phone.tap("Cancel"); Phone.need("Account"); Phone.tap("Sign out"); Phone.need("Sign out?"); Phone.tap("Sign out"); Phone.need("Server address", 20.0)
        Base.signIn()
    }
    @Test fun f_passwordInstead() {
        val name = androidx.test.platform.app.InstrumentationRegistry.getArguments().getString("password") ?: return
        fresh(); Phone.fill("books.example.com", Server.address); Phone.enter(); Phone.tap("Password", 25.0)
        Phone.tap("Username", nth = 1); Phone.type("admin"); Phone.back(); Thread.sleep(400); val field = Phone.nodes().last { it.editable }; Phone.tapAt(field.box.centerX(), field.box.centerY()); Phone.type(name); Phone.back(); Thread.sleep(400)
        Phone.tap("Sign in"); Phone.need("Downloads", 30.0); Phone.stop(); Phone.open(); Phone.need("Downloads", 20.0); check(!Phone.has("Server address")) { "The app forgot the sign-in" }
    }
}
