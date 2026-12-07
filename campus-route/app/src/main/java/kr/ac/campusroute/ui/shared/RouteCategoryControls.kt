package kr.ac.campusroute.ui.shared

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kr.ac.campusroute.sharing.*

const val UNCATEGORIZED="__uncategorized__"

@Composable
fun RouteCategoryControls(data: RouteCategories, selected: String?, onSelect: (String?)->Unit, onChange: (RouteCategories)->Unit) {
    var manage by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<RouteCategory?>(null) }
    var name by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    Row(Modifier.fillMaxWidth().padding(horizontal=18.dp),verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
        LazyRow(Modifier.weight(1f),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            item { CategoryChip("전체",selected==null) {onSelect(null)} }
            item { CategoryChip("미분류",selected==UNCATEGORIZED) {onSelect(UNCATEGORIZED)} }
            items(data.categories,key={it.id}) { category -> CategoryChip(category.name,selected==category.id) {onSelect(category.id)} }
        }
        TextButton(onClick={manage=true}) { Text("카테고리 관리",style=MaterialTheme.typography.labelMedium) }
    }
    if(manage) AlertDialog(onDismissRequest={manage=false},title={Text("내 카테고리")},text={
        Column {
            Text("이 폰에서 경로를 분류합니다. 카테고리를 삭제해도 경로는 미분류에 남아요.",style=MaterialTheme.typography.bodySmall)
            OutlinedTextField(name,{name=it.take(24)},label={Text(if(editing==null) "새 카테고리 이름" else "카테고리 이름 변경")},singleLine=true)
            error?.let { Text(it,color=MaterialTheme.colorScheme.error) }
            TextButton(onClick={
                try { onChange(editing?.let { data.rename(it.id,name) } ?: data.add(name));name="";editing=null;error=null }
                catch(e: Exception) { error=e.message ?: "저장하지 못했습니다." }
            }) { Text(if(editing==null) "추가" else "이름 저장") }
            LazyColumn(Modifier.heightIn(max=230.dp)) {
                items(data.categories,key={it.id}) { category ->
                    Column {
                        Text(category.name)
                        Row {
                            TextButton(onClick={editing=category;name=category.name;error=null}) { Text("이름 변경") }
                            TextButton(onClick={
                                try { onChange(data.delete(category.id));if(selected==category.id) onSelect(null);if(editing?.id==category.id) {editing=null;name=""} }
                                catch(e: Exception) {error="삭제하지 못했습니다."}
                            }) { Text("삭제") }
                        }
                    }
                }
            }
        }
    },confirmButton={TextButton(onClick={manage=false}) {Text("완료")}})
}

@Composable
fun RouteCategoryPicker(data: RouteCategories, routeKey: String, onChange: (RouteCategories)->Unit) {
    var open by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val current=data.categories.firstOrNull { it.id==data.assignments[routeKey] }
    TextButton(onClick={open=true}) { Text("카테고리 · ${current?.name ?: "미분류"}") }
    if(open) AlertDialog(onDismissRequest={open=false},title={Text("경로 카테고리")},text={
        Column {
            error?.let { Text(it,color=MaterialTheme.colorScheme.error) }
            if(data.categories.isEmpty()) Text("목록의 ‘카테고리 관리’에서 먼저 이름을 추가해 주세요.")
            LazyColumn(Modifier.heightIn(max=300.dp)) {
                item { TextButton(onClick={try {onChange(data.assign(routeKey,null));open=false} catch(e: Exception) {error="저장 실패"}}) { Text("미분류") } }
                items(data.categories,key={it.id}) { category ->
                    TextButton(onClick={try {onChange(data.assign(routeKey,category.id));open=false} catch(e: Exception) {error="저장 실패"}}) {Text(category.name)}
                }
            }
        }
    },confirmButton={TextButton(onClick={open=false}) {Text("닫기")}})
}

@Composable
private fun CategoryChip(label: String, selected: Boolean, onClick: ()->Unit) {
    FilterChip(selected=selected,onClick=onClick,label={Text(label)},
        shape=androidx.compose.foundation.shape.RoundedCornerShape(24.dp),border=null,
        colors=FilterChipDefaults.filterChipColors(containerColor=MaterialTheme.colorScheme.surface,
            selectedContainerColor=MaterialTheme.colorScheme.secondaryContainer))
}
