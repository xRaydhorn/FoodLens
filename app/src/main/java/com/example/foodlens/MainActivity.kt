package com.example.foodlens

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlin.concurrent.thread

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) { super.onCreate(savedInstanceState); setContent { FoodLensApp() } }
}

data class FoodEntry(val id:String=UUID.randomUUID().toString(), val date:String, val meal:String, val name:String, val grams:Int, val kcal:Int, val protein:Double, val fat:Double, val carbs:Double, val note:String="")
data class Nutrition(val name:String, val grams:Int, val kcal:Int, val protein:Double, val fat:Double, val carbs:Double, val note:String="")

private class Store(ctx:Context) {
    private val p=ctx.getSharedPreferences("foodlens", Context.MODE_PRIVATE)
    fun get(key:String, def:String="")=p.getString(key,def) ?: def
    fun put(key:String,v:String)=p.edit().putString(key,v).apply()
    fun entries():List<FoodEntry> = try { Gson().fromJson(get("entries","[]"), object:TypeToken<List<FoodEntry>>(){}.type) ?: emptyList() } catch(_:Exception){ emptyList() }
    fun save(e:FoodEntry){ put("entries",Gson().toJson(entries().filterNot{it.id==e.id}+e)) }
    fun delete(id:String){ put("entries",Gson().toJson(entries().filterNot{it.id==id})) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable fun FoodLensApp(){
    val ctx= LocalContext.current; val store= remember{Store(ctx)}
    var tab by remember{ mutableIntStateOf(0) }; var entries by remember{ mutableStateOf(store.entries().sortedByDescending{it.date}) }
    var provider by remember{ mutableStateOf(store.get("provider","openai")) }
    var apiKey by remember{ mutableStateOf(store.get("apiKey")) }; var geminiKey by remember{ mutableStateOf(store.get("geminiKey")) }
    var model by remember{ mutableStateOf(store.get("model","gpt-4.1-mini")) }
    var goal by remember{ mutableIntStateOf(store.get("goal","2000").toIntOrNull()?:2000) }; var goalText by remember{ mutableStateOf(goal.toString()) }; var settingsStatus by remember{ mutableStateOf("") }
    var age by remember{ mutableStateOf(store.get("age")) }; var height by remember{ mutableStateOf(store.get("height")) }; var weight by remember{ mutableStateOf(store.get("weight")) }; var sex by remember{ mutableStateOf(store.get("sex","Мужской")) }; var activity by remember{ mutableStateOf(store.get("activity","Умеренная")) }
    var photo by remember{ mutableStateOf<Bitmap?>(null) }; var photoBase64 by remember{ mutableStateOf("") }; var cameraUri by remember{ mutableStateOf<Uri?>(null) }
    var meal by remember{ mutableStateOf("Обед") }; var extra by remember{ mutableStateOf("") }; var result by remember{ mutableStateOf<Nutrition?>(null) }; var loading by remember{ mutableStateOf(false) }; var status by remember{ mutableStateOf("") }
    var editName by remember{ mutableStateOf("") }; var editGrams by remember{ mutableStateOf("100") }; var editKcal by remember{ mutableStateOf("0") }; var editP by remember{ mutableStateOf("0") }; var editF by remember{ mutableStateOf("0") }; var editC by remember{ mutableStateOf("0") }
    val picker= rememberLauncherForActivityResult(ActivityResultContracts.GetContent()){ uri:Uri? -> if(uri!=null){ try { val bmp=ctx.contentResolver.openInputStream(uri)?.use{BitmapFactory.decodeStream(it)}; if(bmp!=null){ val scaled=scale(bmp); photo=scaled; photoBase64=encode(scaled); status="Фото готово. Проверь, что вес на дисплее весов читается." } } catch(e:Exception){status="Не удалось открыть фото: ${e.message}"} } }
    val camera= rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()){ ok ->
        val uri=cameraUri
        if(ok && uri!=null){
            try {
                val bmp=ctx.contentResolver.openInputStream(uri)?.use{BitmapFactory.decodeStream(it)}
                if(bmp!=null){ val scaled=scale(bmp); photo=scaled; photoBase64=encode(scaled); status="Снимок готов и прикреплён. Можно сразу запускать распознавание." }
                else status="Камера сделала снимок, но не удалось прочитать файл."
            } catch(e:Exception){ status="Не удалось загрузить снимок: ${e.message}" }
        } else { status="Съёмка отменена." }
    }
    val today=SimpleDateFormat("yyyy-MM-dd",Locale.US).format(Date())
    val todayEntries=entries.filter{it.date==today}; val consumed=todayEntries.sumOf{it.kcal}; val remain=goal-consumed
    MaterialTheme(colorScheme=lightColorScheme(primary=androidx.compose.ui.graphics.Color(0xFF236B55),secondary=androidx.compose.ui.graphics.Color(0xFF8AB7A5))) {
        Scaffold(topBar={TopAppBar(title={Column { Text("FoodLens",fontWeight=FontWeight.Bold); Text("Дневник питания по фото",style=MaterialTheme.typography.labelSmall) }})}, bottomBar={NavigationBar {
            NavigationBarItem(selected=tab==0,onClick={tab=0},icon={Icon(Icons.Default.Today,null)},label={Text("Сегодня")})
            NavigationBarItem(selected=tab==1,onClick={tab=1},icon={Icon(Icons.Default.History,null)},label={Text("История")})
            NavigationBarItem(selected=tab==2,onClick={tab=2},icon={Icon(Icons.Default.Settings,null)},label={Text("Настройки")})
        }}) { pad ->
            when(tab){
                0 -> LazyColumn(Modifier.padding(pad).fillMaxSize().padding(16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                    item { Card { Column(Modifier.fillMaxWidth().padding(16.dp)) { Text("Сегодня • $today",style=MaterialTheme.typography.titleMedium); Spacer(Modifier.height(8.dp)); Row(verticalAlignment=Alignment.Bottom){Text("$consumed",style=MaterialTheme.typography.headlineLarge,fontWeight=FontWeight.Bold); Text(" / $goal ккал",modifier=Modifier.padding(start=6.dp,bottom=6.dp))}; LinearProgressIndicator(progress={ (consumed.toFloat()/goal.coerceAtLeast(1)).coerceIn(0f,1f) },modifier=Modifier.fillMaxWidth()); Text(if(remain>=0) "Осталось: $remain ккал" else "Превышение: ${-remain} ккал",modifier=Modifier.padding(top=8.dp)) } } }
                    item { Text("Добавить приём пищи",style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.Bold) }
                    item { Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){ listOf("Завтрак","Обед","Ужин","Перекус").forEach{ FilterChip(selected=meal==it,onClick={meal=it},label={Text(it)}) } } }
                    item { Card { Column(Modifier.fillMaxWidth().padding(14.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                        if(photo!=null) Image(photo!!.asImageBitmap(),null,Modifier.fillMaxWidth().heightIn(max=220.dp))
                        Button(onClick={
                            try {
                                val file=File.createTempFile("foodlens_camera_", ".jpg", ctx.cacheDir)
                                val uri=FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", file)
                                cameraUri=uri
                                camera.launch(uri)
                            } catch(e:Exception){ status="Не удалось открыть камеру: ${e.message}" }
                        },modifier=Modifier.fillMaxWidth(),enabled=!loading){Icon(Icons.Default.PhotoCamera,null); Spacer(Modifier.width(8.dp));Text("Сделать фото камерой")}
                        Button(onClick={picker.launch("image/*")},modifier=Modifier.fillMaxWidth()){Icon(Icons.Default.AddAPhoto,null); Spacer(Modifier.width(8.dp));Text(if(photo==null) "Выбрать фото еды и весов" else "Заменить фото")}
                        OutlinedTextField(value=extra,onValueChange={extra=it},label={Text("Уточнение для ИИ (необязательно)")},placeholder={Text("Например: куриная грудка без масла, вес на весах 235 г")},modifier=Modifier.fillMaxWidth(),minLines=2)
                        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){ OutlinedButton(onClick={provider="openai"},modifier=Modifier.weight(1f),enabled=!loading){Text("ChatGPT")}; OutlinedButton(onClick={provider="gemini"},modifier=Modifier.weight(1f),enabled=!loading){Text("Gemini")} }
                        Button(onClick={
                            if(photoBase64.isBlank()) status="Сначала выбери фото."
                            else if((provider=="openai"&&apiKey.isBlank())||(provider=="gemini"&&geminiKey.isBlank())) status="Добавь API-ключ выбранного сервиса в Настройках."
                            else {
                                loading=true; status="Анализирую фото и показания весов…"
                                val key=if(provider=="openai") apiKey else geminiKey; val p=provider; val m=model; val image=photoBase64; val prompt=extra
                                thread {
                                    try {
                                        val n=Ai.analyze(p,key,m,image,prompt)
                                        android.os.Handler(ctx.mainLooper).post { result=n; editName=n.name; editGrams=n.grams.toString(); editKcal=n.kcal.toString(); editP=n.protein.toString(); editF=n.fat.toString(); editC=n.carbs.toString(); loading=false; status="Проверь распознавание и исправь значения при необходимости." }
                                    } catch(e:Exception) {
                                        android.os.Handler(ctx.mainLooper).post { loading=false; status="Ошибка ИИ: ${e.message}" }
                                    }
                                }
                            }
                        },modifier=Modifier.fillMaxWidth(),enabled=!loading){ if(loading) CircularProgressIndicator(Modifier.size(18.dp),strokeWidth=2.dp) else Icon(Icons.Default.AutoAwesome,null); Spacer(Modifier.width(8.dp));Text("Распознать и рассчитать") }
                        if(status.isNotBlank()) Text(status,style=MaterialTheme.typography.bodySmall)
                    } } }
                    if(result!=null) item { Card { Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                        Text("Проверка результата",style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.Bold)
                        OutlinedTextField(editName,{editName=it},label={Text("Что за блюдо / продукты")},modifier=Modifier.fillMaxWidth())
                        OutlinedTextField(editGrams,{editGrams=it},label={Text("Вес, г")},modifier=Modifier.fillMaxWidth())
                        OutlinedTextField(editKcal,{editKcal=it},label={Text("Калории, ккал")},modifier=Modifier.fillMaxWidth())
                        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){OutlinedTextField(editP,{editP=it},label={Text("Белки, г")},modifier=Modifier.weight(1f));OutlinedTextField(editF,{editF=it},label={Text("Жиры, г")},modifier=Modifier.weight(1f));OutlinedTextField(editC,{editC=it},label={Text("Углеводы, г")},modifier=Modifier.weight(1f))}
                        Text(result!!.note,style=MaterialTheme.typography.bodySmall)
                        Button(onClick={ val e=FoodEntry(date=today,meal=meal,name=editName.ifBlank{"Приём пищи"},grams=editGrams.toIntOrNull()?:0,kcal=editKcal.toIntOrNull()?:0,protein=editP.toDoubleOrNull()?:0.0,fat=editF.toDoubleOrNull()?:0.0,carbs=editC.toDoubleOrNull()?:0.0,note=result!!.note);store.save(e);entries=store.entries().sortedByDescending{it.date};result=null;photo=null;photoBase64="";extra="";status="Добавлено в дневник." },modifier=Modifier.fillMaxWidth()){Icon(Icons.Default.Save,null);Spacer(Modifier.width(8.dp));Text("Подтвердить и добавить в дневник")}
                    } } }
                    item { Text("Записи за сегодня",style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.Bold) }
                    items(todayEntries){ EntryCard(it) }
                }
                1 -> { val days=entries.groupBy{it.date}.toSortedMap(compareByDescending{it}); LazyColumn(Modifier.padding(pad).fillMaxSize().padding(16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){ item{Text("История питания",style=MaterialTheme.typography.headlineSmall,fontWeight=FontWeight.Bold)}; if(entries.isEmpty()) item{Text("Пока нет записей. Добавь первый приём пищи на вкладке «Сегодня».")}; days.forEach{(date,dayItems)-> item{Text(date,style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.Bold)}; item{Text("Итого: ${dayItems.sumOf{it.kcal}} ккал • Б ${dayItems.sumOf{it.protein}.toInt()} г • Ж ${dayItems.sumOf{it.fat}.toInt()} г • У ${dayItems.sumOf{it.carbs}.toInt()} г")}; items(dayItems){e-> Row(verticalAlignment=Alignment.CenterVertically){Box(Modifier.weight(1f)){EntryCard(e)}; IconButton(onClick={store.delete(e.id);entries=store.entries().sortedByDescending{it.date}}){Icon(Icons.Default.Delete,null)} } } } } }
                else -> Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                    Text("Настройки",style=MaterialTheme.typography.headlineSmall,fontWeight=FontWeight.Bold)
                    Text("Подключение ИИ",style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.Bold)
                    OutlinedTextField(apiKey,{apiKey=it;settingsStatus=""},label={Text("OpenAI API key")},modifier=Modifier.fillMaxWidth(),singleLine=true)
                    OutlinedTextField(model,{model=it;settingsStatus=""},label={Text("Модель OpenAI")},modifier=Modifier.fillMaxWidth(),singleLine=true)
                    OutlinedTextField(geminiKey,{geminiKey=it;settingsStatus=""},label={Text("Google Gemini API key")},modifier=Modifier.fillMaxWidth(),singleLine=true)
                    Text("Ключи хранятся локально на устройстве. Запросы с фото отправляются напрямую выбранному провайдеру.",style=MaterialTheme.typography.bodySmall)
                    Divider(); Text("Норма калорий",style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.Bold)
                    OutlinedTextField(goalText,{goalText=it;goal=it.toIntOrNull()?:goal;settingsStatus=""},label={Text("Цель ккал в день")},modifier=Modifier.fillMaxWidth())
                    Text("Калькулятор базовой нормы (Mifflin–St Jeor)",style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.Bold)
                    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){OutlinedTextField(age,{age=it;settingsStatus=""},label={Text("Возраст")},modifier=Modifier.weight(1f));OutlinedTextField(height,{height=it;settingsStatus=""},label={Text("Рост, см")},modifier=Modifier.weight(1f));OutlinedTextField(weight,{weight=it;settingsStatus=""},label={Text("Вес, кг")},modifier=Modifier.weight(1f))}
                    Text("Пол"); Row { listOf("Мужской","Женский").forEach{FilterChip(selected=sex==it,onClick={sex=it;settingsStatus=""},label={Text(it)},modifier=Modifier.padding(end=8.dp))} }
                    Text("Активность"); listOf("Минимальная","Низкая","Умеренная","Высокая","Очень высокая").forEach{FilterChip(selected=activity==it,onClick={activity=it;settingsStatus=""},label={Text(it)})}
                    val a=age.toIntOrNull();val h=height.toDoubleOrNull();val w=weight.toDoubleOrNull(); val bmr=if(a!=null&&h!=null&&w!=null) (10*w+6.25*h-5*a+(if(sex=="Мужской")5 else -161)).toInt() else null
                    val mult=when(activity){"Минимальная"->1.2;"Низкая"->1.375;"Умеренная"->1.55;"Высокая"->1.725;else->1.9}
                    if(bmr!=null){Card { Column(Modifier.padding(14.dp)){Text("Основной обмен: $bmr ккал");Text("Поддержание веса: ${(bmr*mult).toInt()} ккал");Text("Ориентир для снижения веса: ${(bmr*mult-300).toInt()}–${(bmr*mult-500).toInt()} ккал");Button(onClick={goal=(bmr*mult).toInt();goalText=goal.toString();settingsStatus=""}){Text("Установить поддержание как цель")}} }}
                    Button(onClick={ val parsedGoal=goalText.toIntOrNull(); if(parsedGoal==null||parsedGoal<=0){settingsStatus="Укажи корректную цель калорий больше нуля."}else{goal=parsedGoal;store.put("provider",provider);store.put("apiKey",apiKey);store.put("model",model);store.put("geminiKey",geminiKey);store.put("goal",goal.toString());store.put("age",age);store.put("height",height);store.put("weight",weight);store.put("sex",sex);store.put("activity",activity);settingsStatus="Настройки сохранены."} },modifier=Modifier.fillMaxWidth()){Icon(Icons.Default.Save,null);Spacer(Modifier.width(8.dp));Text("Сохранить настройки")}
                    if(settingsStatus.isNotBlank()) Text(settingsStatus,style=MaterialTheme.typography.bodySmall,color=if(settingsStatus=="Настройки сохранены.") MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                    Text("Расчёт — ориентировочный. При беременности, заболеваниях или лечебной диете норму лучше согласовать со специалистом.",style=MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable private fun EntryCard(e:FoodEntry){ Card { Column(Modifier.fillMaxWidth().padding(12.dp)){Row(verticalAlignment=Alignment.CenterVertically){Text(e.meal,style=MaterialTheme.typography.labelLarge);Spacer(Modifier.weight(1f));Text("${e.kcal} ккал",fontWeight=FontWeight.Bold)};Text(e.name,style=MaterialTheme.typography.titleMedium);Text("${e.grams} г • Б ${e.protein} г • Ж ${e.fat} г • У ${e.carbs} г",style=MaterialTheme.typography.bodySmall)} } }
private fun scale(b:Bitmap):Bitmap { val max=1400f; val ratio=minOf(1f,max/b.width,max/b.height); return Bitmap.createScaledBitmap(b,(b.width*ratio).toInt().coerceAtLeast(1),(b.height*ratio).toInt().coerceAtLeast(1),true) }
private fun encode(b:Bitmap):String { val out=ByteArrayOutputStream();b.compress(Bitmap.CompressFormat.JPEG,82,out);return android.util.Base64.encodeToString(out.toByteArray(),android.util.Base64.NO_WRAP) }

private object Ai {
    private val client=OkHttpClient()
    private val schema="Верни только JSON-объект без markdown: {\"name\":\"название блюда и состав\",\"grams\":число,\"kcal\":число,\"protein\":число,\"fat\":число,\"carbs\":число,\"note\":\"что распознано, уверенность, прочитанный вес с дисплея и сомнения\"}. Анализируй именно съедобную порцию. Если на фото есть весы, внимательно прочитай дисплей и используй его как вес порции, не включая тару если она обнулена. Не выдумывай цифры с нечитаемого дисплея: оцени вес по виду и явно укажи это в note. Пищевая ценность должна соответствовать указанному весу. Если несколько продуктов — суммируй их и перечисли в name."
    fun analyze(provider:String,key:String,model:String,image:String,extra:String):Nutrition {
        val prompt="$schema\nУточнение пользователя: ${extra.ifBlank{"нет"}}\nЕсли продукт или вес распознаны неоднозначно, выбери наиболее вероятный вариант, отметь сомнение и дай консервативную оценку."
        val json=if(provider=="openai") openai(key,model,image,prompt) else gemini(key,image,prompt)
        val root=JSONObject(json);return Nutrition(root.optString("name","Неизвестное блюдо"),root.optInt("grams",100),root.optInt("kcal",0),root.optDouble("protein",0.0),root.optDouble("fat",0.0),root.optDouble("carbs",0.0),root.optString("note",""))
    }
    private fun openai(key:String,model:String,img:String,prompt:String):String {
        val content=JSONArray().put(JSONObject().put("type","input_text").put("text",prompt)).put(JSONObject().put("type","input_image").put("image_url","data:image/jpeg;base64,$img"))
        val body=JSONObject().put("model",model.ifBlank{"gpt-4.1-mini"}).put("input",JSONArray().put(JSONObject().put("role","user").put("content",content))).toString()
        val req=Request.Builder().url("https://api.openai.com/v1/responses").header("Authorization","Bearer $key").post(body.toRequestBody("application/json".toMediaType())).build()
        client.newCall(req).execute().use{r->val s=r.body?.string().orEmpty();if(!r.isSuccessful)throw Exception("OpenAI ${r.code}: ${s.take(300)}");val out=JSONObject(s).getJSONArray("output");for(i in 0 until out.length()){val c=out.getJSONObject(i).optJSONArray("content")?:continue;for(j in 0 until c.length()){val t=c.getJSONObject(j);if(t.optString("type")=="output_text")return clean(t.getString("text"))}};throw Exception("Пустой ответ OpenAI")}
    }
    private fun gemini(key:String,img:String,prompt:String):String {
        val part=JSONObject().put("inline_data",JSONObject().put("mime_type","image/jpeg").put("data",img));val text=JSONObject().put("text",prompt)
        val body=JSONObject().put("contents",JSONArray().put(JSONObject().put("parts",JSONArray().put(text).put(part)))).put("generationConfig",JSONObject().put("responseMimeType","application/json")).toString()
        val req=Request.Builder().url("https://generativelanguage.googleapis.com/v1beta/models/gemini-3.5-flash-lite:generateContent").header("x-goog-api-key",key).post(body.toRequestBody("application/json".toMediaType())).build()
        client.newCall(req).execute().use{r->val s=r.body?.string().orEmpty();if(!r.isSuccessful)throw Exception("Gemini ${r.code}: ${s.take(300)}");return clean(JSONObject(s).getJSONArray("candidates").getJSONObject(0).getJSONObject("content").getJSONArray("parts").getJSONObject(0).getString("text"))}
    }
    private fun clean(s:String):String { val t=s.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim();val a=t.indexOf('{');val b=t.lastIndexOf('}');if(a<0||b<a)throw Exception("ИИ вернул ответ не в формате JSON: ${t.take(150)}");return t.substring(a,b+1) }
}
