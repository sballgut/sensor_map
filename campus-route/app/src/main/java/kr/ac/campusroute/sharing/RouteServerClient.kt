package kr.ac.campusroute.sharing

import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder

class RouteServerException(val status: Int): Exception(when(status) {
    401 -> "앱 토큰을 확인하세요."
    404 -> "경로가 없거나 서버에서 아직 지원하지 않는 기능입니다."
    409 -> "서버 상태와 충돌합니다. 같은 제출 내용인지 확인하세요."
    400 -> "서버가 경로 형식을 거부했습니다."
    else -> "서버 응답 오류 ($status)"
})
class RouteServerClient(server: String, private val token: String) {
    val base=server.trim().trimEnd('/')
    init {
        val uri=URI(base)
        require(uri.scheme in listOf("http","https") && !uri.host.isNullOrBlank() && uri.rawUserInfo==null && uri.rawQuery==null && uri.rawFragment==null && uri.path.isNullOrEmpty()) { "서버 주소 형식이 잘못됐습니다." }
        require(token.isNotBlank() && !token.contains('\n') && !token.contains('\r')) { "APP_TOKEN을 입력하세요." }
    }
    fun request(path: String, body: String?=null): String {
        val c=URI(base+path).toURL().openConnection() as HttpURLConnection
        c.connectTimeout=6000; c.readTimeout=10000; c.instanceFollowRedirects=false; c.useCaches=false
        c.setRequestProperty("Authorization","Bearer $token")
        try {
            if(body!=null) {
                val bytes=body.toByteArray();require(bytes.size<=4_000_000)
                c.requestMethod="POST";c.doOutput=true;c.setFixedLengthStreamingMode(bytes.size)
                c.setRequestProperty("Content-Type","application/json")
                c.outputStream.use { it.write(bytes) }
            }
            if(c.responseCode!=200) throw RouteServerException(c.responseCode)
            return c.inputStream.use { input ->
                val out=java.io.ByteArrayOutputStream();val buf=ByteArray(8192)
                while(true) { val n=input.read(buf); if(n<0) break; require(out.size()+n<=4_000_000) { "서버 응답 크기 초과" };out.write(buf,0,n) }
                out.toString("UTF-8")
            }
        } finally { c.disconnect() }
    }
    fun catalog()=ServerRouteCodec.catalog(request("/v1/routes"))
    fun detail(id: String)=request("/v1/routes/"+URLEncoder.encode(id,"UTF-8"))
    fun submit(body: String): Pair<String,String> {
        val health=ServerRouteCodec.objectFrom(request("/health"))
        check(health["candidate_submission_idempotency"]?.asBoolean==true) { "서버 중복 방지 기능이 필요합니다." }
        return confirmed(request("/v1/candidates",body))
    }
    companion object {
        fun confirmed(text: String): Pair<String,String> {
            val o=ServerRouteCodec.objectFrom(text)
            val id=o["candidate_id"]?.asString ?: error("서버 제출 번호가 없습니다.")
            val status=o["status"]?.asString ?: error("서버 제출 상태가 없습니다.")
            require(id.isNotBlank() && status in listOf("submitted","under_review","approved","rejected","published","withdrawn")) { "제출 확인 응답이 올바르지 않습니다." }
            return id to status
        }
    }
}
