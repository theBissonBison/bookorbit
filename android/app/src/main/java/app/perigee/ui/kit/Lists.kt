package app.perigee.ui.kit

import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.grid.LazyGridItemScope
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.runtime.Composable

/**
 * Keys for the rows of a list, each used once. Two rows with one key stop the app, and a server may well name
 * something twice or leave its number out. A repeated key gets a number of its own.
 */
fun <T> uniqueKeys(list: List<T>, key: (T) -> Any): List<Any> {
    val seen = HashSet<Any>(list.size * 2)
    return list.mapIndexed { i, x -> var k = key(x); while (!seen.add(k)) k = "$k#$i"; k }
}

fun <T> LazyListScope.items(list: List<T>, key: ((T) -> Any)? = null, content: @Composable LazyItemScope.(T) -> Unit) {
    val keys = key?.let { uniqueKeys(list, it) }
    items(list.size, keys?.let { k -> { i: Int -> k[i] } }) { content(list[it]) }
}

fun <T> LazyGridScope.items(list: List<T>, key: ((T) -> Any)? = null, content: @Composable LazyGridItemScope.(T) -> Unit) {
    val keys = key?.let { uniqueKeys(list, it) }
    items(list.size, keys?.let { k -> { i: Int -> k[i] } }) { content(list[it]) }
}
