package kr.ac.campusroute.ui.shared

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
internal fun SharedRouteEmptyCard(busy: Boolean, onImport: () -> Unit, onServer: () -> Unit) {
    val colors=MaterialTheme.colorScheme
    Surface(Modifier.fillMaxWidth().padding(horizontal=18.dp),shape=RoundedCornerShape(28.dp),color=colors.surface) {
        Column(Modifier.padding(24.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
            Surface(shape=CircleShape,color=colors.secondaryContainer) {
                Canvas(Modifier.padding(14.dp).size(26.dp)) {
                    val w=size.width;val h=size.height
                    val path=Path().apply {
                        moveTo(w*.2f,h*.75f);lineTo(w*.2f,h*.4f)
                        quadraticTo(w*.2f,h*.2f,w*.4f,h*.2f);lineTo(w*.85f,h*.2f)
                        moveTo(w*.65f,0f);lineTo(w*.85f,h*.2f);lineTo(w*.65f,h*.4f)
                    }
                    drawPath(path,colors.primary,style=Stroke(2.dp.toPx(),cap=StrokeCap.Round))
                    drawCircle(colors.primary,w*.08f,Offset(w*.2f,h*.85f),style=Stroke(2.dp.toPx()))
                }
            }
            Spacer(Modifier.height(4.dp))
            Text("아직 받은 경로가 없어요",style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.Bold)
            Text("전달받은 캠퍼스 경로 JSON 파일을 가져오면 이곳에 보관됩니다. 목록에서 선택해 초록색 경로를 확인하고 안내를 시작할 수 있어요.",
                style=MaterialTheme.typography.bodyMedium,color=colors.onSurfaceVariant)
            Spacer(Modifier.height(2.dp))
            Button(onClick=onImport,enabled=!busy,modifier=Modifier.fillMaxWidth().heightIn(min=48.dp)) {
                Canvas(Modifier.size(18.dp)) {
                    val w=size.width;val h=size.height
                    val path=Path().apply {
                        moveTo(w*.5f,h*.1f);lineTo(w*.5f,h*.65f)
                        moveTo(w*.25f,h*.4f);lineTo(w*.5f,h*.65f);lineTo(w*.75f,h*.4f)
                        moveTo(w*.15f,h*.65f);lineTo(w*.15f,h*.9f);lineTo(w*.85f,h*.9f);lineTo(w*.85f,h*.65f)
                    }
                    drawPath(path,if(busy) colors.onSurfaceVariant else colors.onPrimary,style=Stroke(2.dp.toPx(),cap=StrokeCap.Round))
                }
                Spacer(Modifier.width(8.dp))
                Text(if(busy) "가져오는 중…" else "파일 가져오기",fontWeight=FontWeight.Bold)
            }
            FilledTonalButton(onClick=onServer,enabled=!busy,modifier=Modifier.fillMaxWidth().heightIn(min=48.dp),
                colors=ButtonDefaults.filledTonalButtonColors(contentColor=colors.primary)) { Text("서버에서 경로 받기") }
        }
    }
}

@Composable
internal fun SharedRouteStorageNote() {
    Row(Modifier.padding(horizontal=24.dp),horizontalArrangement=Arrangement.spacedBy(10.dp)) {
        Text("ⓘ",color=MaterialTheme.colorScheme.onSurfaceVariant)
        Text("서버에서 받은 경로도 기기에 보관됩니다. 이동 기록은 안내 화면에서 동의한 경우에만 별도로 저장합니다.",
            style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
