package app.perigee.data

import app.perigee.core.J
import app.perigee.core.jo
import app.perigee.core.objOrEmpty
import app.perigee.net.Api
import app.perigee.net.Session

/** Settings that belong to the account, so the web and other phones see them too. */
object Account {
    /** The server replaces each named setting as a whole, so send complete values. */
    suspend fun save(settings: J) {
        Api.patch("/users/me/settings", jo("settings" to settings))
        Session.updateUser(Api.live("/auth/me").objOrEmpty())
    }
}
