package kr.ac.campusroute.ui.shared

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import kr.ac.campusroute.domain.model.Campus

/** The name shown for a destination ID; a route may name a destination this map does not have. */
fun Campus.destinationLabel(id: String?): String = destinations.firstOrNull { it.id==id }?.name ?: "알 수 없는 목적지"

/**
 * The search word and the destination filter of a route list (RF-67). The server list and the stored list use the
 * same controls; the filtering itself is `searchRoutes`. [choices] are destination ID to name.
 */
@Composable
fun RouteSearchControls(query: String, onQuery: (String) -> Unit, destinationId: String?, destinationName: String?,
                        choices: List<Pair<String,String>>, onDestination: (String?) -> Unit, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    Column(modifier,verticalArrangement=Arrangement.spacedBy(8.dp)) {
        TextField(query,onQuery,placeholder={Text("경로 이름·출발 위치 검색",style=MaterialTheme.typography.bodyMedium)},singleLine=true,modifier=Modifier.fillMaxWidth(),
            shape=RoundedCornerShape(28.dp),textStyle=MaterialTheme.typography.bodyMedium,
            colors=TextFieldDefaults.colors(focusedContainerColor=MaterialTheme.colorScheme.surface,unfocusedContainerColor=MaterialTheme.colorScheme.surface,
                focusedIndicatorColor=Color.Transparent,unfocusedIndicatorColor=Color.Transparent))
        Box {
            FilledTonalButton(onClick={open=true}) { Text("목적지: "+(if(destinationId==null) "전체" else destinationName ?: destinationId)+" ⌄",style=MaterialTheme.typography.labelMedium) }
            DropdownMenu(expanded=open,onDismissRequest={open=false}) {
                DropdownMenuItem(text={Text("전체")},onClick={onDestination(null);open=false})
                choices.forEach { (id,name) -> DropdownMenuItem(text={Text(name)},onClick={onDestination(id);open=false}) }
            }
        }
    }
}
