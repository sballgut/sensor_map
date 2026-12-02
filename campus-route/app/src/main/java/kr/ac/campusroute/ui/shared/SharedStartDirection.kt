package kr.ac.campusroute.ui.shared

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.unit.dp
import kr.ac.campusroute.ui.CampusState
import kotlin.math.ceil

@Composable
fun SharedStartDirection(state: CampusState, headingDegrees: Double?) {
    val direction=state.sharedStraightLine ?: return
    Surface(tonalElevation=2.dp) {
        Row(Modifier.fillMaxWidth().padding(10.dp),verticalAlignment=Alignment.CenterVertically) {
            if(state.location.canFollow) Text("↑",Modifier.padding(horizontal=12.dp).rotate((Math.toDegrees(direction.bearingRadians)-(headingDegrees ?: 0.0)).toFloat()),style=MaterialTheme.typography.headlineMedium)
            Column(Modifier.weight(1f)) {
                Text("공유 시작점까지 직선 ${ceil(direction.distanceMetres).toInt()}m",style=MaterialTheme.typography.labelLarge)
                Text(if(!state.location.canFollow) "위치 갱신 후 다시 시도해 주세요." else if(headingDegrees==null) "북쪽 기준 방향 · 계산 시점 거리 · 보행 경로 아님" else "바라보는 방향 기준 · 계산 시점 거리 · 보행 경로 아님",style=MaterialTheme.typography.bodySmall)
            }
        }
    }
}
