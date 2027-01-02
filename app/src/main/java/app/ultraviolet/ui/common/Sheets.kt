package app.ultraviolet.ui.common

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable

/** For a bottom sheet that opens all the way at once; [halfFirst]: with a stop half way up, for one that shows the gist there. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun rememberFullSheetState(halfFirst: Boolean = false): SheetState = rememberBottomSheetState(
    SheetValue.Hidden,
    if (halfFirst) setOf(SheetValue.Hidden, SheetValue.PartiallyExpanded, SheetValue.Expanded) else setOf(SheetValue.Hidden, SheetValue.Expanded),
)
