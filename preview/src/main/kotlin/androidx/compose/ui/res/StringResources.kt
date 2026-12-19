// Desktop stand-ins for the Android string resource functions the shared screens call.
package androidx.compose.ui.res

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import org.qaqrevival.amr.preview.PreviewStrings

@Composable
@ReadOnlyComposable
fun stringResource(id: Int): String = PreviewStrings.string(id)

@Composable
@ReadOnlyComposable
fun stringResource(id: Int, vararg formatArgs: Any): String = PreviewStrings.string(id, *formatArgs)

@Composable
@ReadOnlyComposable
fun pluralStringResource(id: Int, count: Int): String = PreviewStrings.plural(id, count)

@Composable
@ReadOnlyComposable
fun pluralStringResource(id: Int, count: Int, vararg formatArgs: Any): String = PreviewStrings.plural(id, count, *formatArgs)
