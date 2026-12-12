package io.github.joroizin.callrecorder.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.joroizin.callrecorder.R

// The pieces every screen is built from: a top bar with a back arrow, a section label, a white
// card that groups rows, and the rows themselves.

/** Digits of equal width, so times and durations line up and do not jitter while counting. */
const val TABULAR_FIGURES = "tnum"

/** How far cards sit from the screen edge. */
val CARD_MARGIN = 12.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScreenTopBar(title: String, onBack: () -> Unit, actions: @Composable RowScope.() -> Unit = {}) {
    TopAppBar(
        title = { Text(title) },
        navigationIcon = {
            IconButton(onClick = onBack) {
                Icon(painterResource(R.drawable.ic_back), contentDescription = "Back")
            }
        },
        actions = actions,
    )
}

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        color = appColors.accentText,
        modifier = modifier
            .padding(start = 26.dp, end = 26.dp, top = 20.dp, bottom = 8.dp)
            .semantics { heading() },
    )
}

/** A white card that holds a group of rows. */
@Composable
fun GroupCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier
            .padding(horizontal = CARD_MARGIN)
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .background(appColors.card),
        content = content,
    )
}

/** A paragraph of explanation on the screen's ground, lined up with the section labels. */
@Composable
fun SectionText(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.padding(horizontal = 26.dp),
    )
}

@Composable
private fun RowScope.RowText(title: String, description: String?) {
    Column(Modifier.weight(1f).padding(end = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        if (description != null) {
            Text(
                description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private val ROW = Modifier.fillMaxWidth().heightIn(min = 64.dp)
private val ROW_PADDING = Modifier.padding(horizontal = 16.dp, vertical = 11.dp)

@Composable
fun SwitchRow(
    title: String,
    description: String?,
    checked: Boolean,
    leading: (@Composable () -> Unit)? = null,
    onChange: (Boolean) -> Unit,
) {
    Row(
        // One switch for a screen reader, with the title and description as its label.
        ROW.toggleable(value = checked, role = Role.Switch, onValueChange = onChange).then(ROW_PADDING),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leading != null) {
            leading()
            Spacer(Modifier.width(14.dp))
        }
        RowText(title, description)
        Switch(checked = checked, onCheckedChange = null)
    }
}

/** A row that opens something, with the current value or the action's name at its end. */
@Composable
fun ValueRow(title: String, description: String?, value: String, onClick: () -> Unit) {
    Row(
        ROW.clickable(role = Role.Button, onClick = onClick).then(ROW_PADDING),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RowText(title, description)
        Text(value, style = MaterialTheme.typography.labelLarge, color = appColors.accentText)
    }
}

/** A title and description with a row of choices under it, one of which is picked. */
@Composable
fun ChoiceRow(
    title: String,
    description: String,
    options: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 11.dp, bottom = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row { RowText(title, description) }
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(appColors.well)
                .padding(4.dp)
                .selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            options.forEachIndexed { index, label ->
                val picked = index == selected
                Box(
                    Modifier
                        .weight(1f)
                        .height(44.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (picked) MaterialTheme.colorScheme.primary else Color.Transparent)
                        .selectable(selected = picked, role = Role.RadioButton, onClick = { onSelect(index) }),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        label,
                        style = MaterialTheme.typography.labelLarge,
                        color = if (picked) MaterialTheme.colorScheme.onPrimary
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}
