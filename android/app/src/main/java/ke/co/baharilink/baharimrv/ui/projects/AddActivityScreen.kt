package ke.co.baharilink.baharimrv.ui.projects

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import ke.co.baharilink.baharimrv.R
import ke.co.baharilink.baharimrv.ui.components.BahariAppBar

/**
 * Stub form, kept as the stub it is. The five values below live in local [remember] state with
 * no ViewModel, no DTO binding and no validation, and [projectId] is never read — the "Save"
 * button only pops the back stack. Wiring it to the repository is a separate change; this screen
 * now says so on screen instead of letting the label promise work that does not happen.
 */
@Composable
fun AddActivityScreen(
    projectId: String,
    onBack: () -> Unit,
) {
    var plotId by remember { mutableStateOf("") }
    var activityType by remember { mutableStateOf("mangrove_restoration") }
    var methodologyVersion by remember { mutableStateOf("1.0") }
    var start by remember { mutableStateOf("") }
    var end by remember { mutableStateOf("") }

    Column(modifier = Modifier.fillMaxSize()) {
        // No back arrow: the stub has no other exit, and the bottom "Back" is the one control
        // this screen really does wire up.
        BahariAppBar(title = stringResource(R.string.proj_activity_title))

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedTextField(value = plotId, onValueChange = { plotId = it }, label = { Text(stringResource(R.string.home_plot_id_label)) }, singleLine = true, shape = MaterialTheme.shapes.small, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = activityType, onValueChange = { activityType = it }, label = { Text(stringResource(R.string.plant_row_activity_type)) }, singleLine = true, shape = MaterialTheme.shapes.small, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = methodologyVersion, onValueChange = { methodologyVersion = it }, label = { Text(stringResource(R.string.proj_field_methodology_version)) }, singleLine = true, shape = MaterialTheme.shapes.small, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = start, onValueChange = { start = it }, label = { Text(stringResource(R.string.proj_field_reporting_start)) }, singleLine = true, shape = MaterialTheme.shapes.small, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = end, onValueChange = { end = it }, label = { Text(stringResource(R.string.proj_field_reporting_end)) }, singleLine = true, shape = MaterialTheme.shapes.small, modifier = Modifier.fillMaxWidth())
            Button(onClick = onBack, modifier = Modifier.fillMaxWidth().height(48.dp)) { Text(stringResource(R.string.proj_action_save_stub)) }
            OutlinedButton(onClick = onBack, modifier = Modifier.fillMaxWidth().height(48.dp)) { Text(stringResource(R.string.common_back)) }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(MaterialTheme.shapes.extraSmall)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.extraSmall)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.Info, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.height(18.dp))
                    Text(
                        stringResource(R.string.proj_activity_not_saved_title),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                Text(
                    stringResource(
                        R.string.proj_activity_not_saved_body,
                        stringResource(R.string.proj_action_save_stub),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
