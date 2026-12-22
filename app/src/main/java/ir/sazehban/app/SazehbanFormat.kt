package ir.sazehban.app

import java.math.BigDecimal
import java.time.LocalDate
import java.util.Locale
object SazehbanFormat {
 /** Exact legacy unit conversion; throws rather than silently overflowing a stored amount. */
 fun tomanToRialExact(value: Long): Long = Math.multiplyExact(value, 10L)

 fun normalizeDigits(value:String):String=buildString{value.forEach{c->append(when(c){in '۰'..'۹'->('0'.code+c.code-'۰'.code).toChar();in '٠'..'٩'->('0'.code+c.code-'٠'.code).toChar();else->c})}}
 fun groupDigits(value:String):String{val s=normalizeDigits(value).filter{it.isDigit()};return s.reversed().chunked(3).joinToString(",").reversed()}
 /** Normalize user-entered numeric text without changing its numeric meaning. */
 fun normalizeNumericInput(value:String):String = normalizeDigits(value)
  .replace("٫", ".")
  .filterNot { it.isWhitespace() }
 /** Strict non-negative decimal parser with validated thousands grouping. */
 fun parseDecimal(value:String, maxFractionDigits:Int=6):BigDecimal? {
  if(maxFractionDigits<0) return null
  val normalized=normalizeNumericInput(value)
  val integerPart="(?:[0-9]+|[0-9]{1,3}(?:[,،٬][0-9]{3})+)"
  val pattern=Regex("$integerPart(?:\\.[0-9]{0,$maxFractionDigits})?")
  if(!pattern.matches(normalized)) return null
  val canonical=normalized.filterNot { it==',' || it=='،' || it=='٬' }
  return runCatching { BigDecimal(canonical) }.getOrNull()
 }
 fun parseRial(value:String):Long? {
  val compact=normalizeDigits(value).filterNot { it.isWhitespace() || it=='\u00A0' }
  if(compact.isEmpty()) return null
  val plain=compact.matches(Regex("[0-9]+"))
  val grouped=compact.matches(Regex("[0-9]{1,3}([,،٬][0-9]{3})+"))
  if(!plain && !grouped) return null
  return compact.filterNot { it==',' || it=='،' || it=='٬' }.toLongOrNull()
 }
 fun formatRial(value:Long)=String.format(Locale.US,"%,d",value)+" ریال"
 fun jalaliDateTime(year:Int,month:Int,day:Int,hour:Int,minute:Int):String {
  require(hour in 0..23) { "hour must be between 0 and 23" }
  require(minute in 0..59) { "minute must be between 0 and 59" }
  return jalaliDate(year,month,day)+" %02d:%02d".format(Locale.US,hour,minute)
 }
 fun jalaliDate(year:Int,month:Int,day:Int):String{
  require(year >= 1600) { "Gregorian year must be 1600 or later" }
  LocalDate.of(year,month,day)
  val gdm=intArrayOf(0,31,59,90,120,151,181,212,243,273,304,334);val gy=year-1600;val gm=month-1;val gd=day-1
  var days=365*gy+(gy+3)/4-(gy+99)/100+(gy+399)/400;days+=gdm[gm]+gd
  if(gm>1&&((year%4==0&&year%100!=0)||year%400==0))days++
  var jdays=days-79;val cycles=jdays/12053;jdays%=12053;var jy=979+33*cycles+4*(jdays/1461);jdays%=1461
  if(jdays>=366){jy+=(jdays-1)/365;jdays=(jdays-1)%365}
  val jm:Int;val jd:Int
  if(jdays<186){jm=1+jdays/31;jd=1+jdays%31}else{jm=7+(jdays-186)/30;jd=1+(jdays-186)%30}
  return "%04d/%02d/%02d".format(Locale.US,jy,jm,jd)
 }
}
