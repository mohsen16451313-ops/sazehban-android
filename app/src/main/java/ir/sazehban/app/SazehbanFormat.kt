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

 /** Parse a Jalali date entered as yyyy/MM/dd (or yyyy-MM-dd) into epoch millis.
  * Gregorian ISO dates (year >= 1600) remain accepted for legacy compatibility.
  */
 fun parseDateInputToEpochMillis(value: String, zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): Long? {
  val normalized = normalizeDigits(value).trim()
  val match = Regex("^(\\d{4})[-/](\\d{1,2})[-/](\\d{1,2})$").matchEntire(normalized) ?: return null
  val year = match.groupValues[1].toIntOrNull() ?: return null
  val month = match.groupValues[2].toIntOrNull() ?: return null
  val day = match.groupValues[3].toIntOrNull() ?: return null
  val date = runCatching {
   if (year in 979..1599) jalaliToGregorian(year, month, day)
   else if (year >= 1600) LocalDate.of(year, month, day)
   else return null
  }.getOrNull() ?: return null
  return date.atStartOfDay(zone).toInstant().toEpochMilli()
 }

 /** Convert a Jalali calendar date to Gregorian using the 33-year cycle,
  * then round-trip through the canonical converter to reject invalid leap days.
  */
 fun jalaliToGregorian(year: Int, month: Int, day: Int): LocalDate {
  require(year in 979..3177) { "سال شمسی خارج از محدوده پشتیبانی است." }
  require(month in 1..12) { "ماه شمسی معتبر نیست." }
  require(day in 1..31) { "روز شمسی معتبر نیست." }
  val expectedNewYear = "%04d/01/01".format(Locale.US, year)
  val gregorianYear = year + 621
  val startOfJalaliYear = (18..25).asSequence()
   .map { LocalDate.of(gregorianYear, 3, it) }
   .firstOrNull { jalaliDate(it.year, it.monthValue, it.dayOfMonth) == expectedNewYear }
   ?: throw IllegalArgumentException("ابتدای سال شمسی قابل محاسبه نیست.")
  val offset = when (month) {
   in 1..6 -> (month - 1) * 31 + day - 1
   in 7..11 -> 186 + (month - 7) * 30 + day - 1
   else -> 336 + day - 1
  }
  val gregorian = startOfJalaliYear.plusDays(offset.toLong())
  val expected = "%04d/%02d/%02d".format(Locale.US, year, month, day)
  require(jalaliDate(gregorian.year, gregorian.monthValue, gregorian.dayOfMonth) == expected) {
   "تاریخ شمسی واقعی نیست یا روز پایانی سال کبیسه معتبر نیست."
  }
  return gregorian
 }

 fun formatEpochMillisJalali(epochMillis: Long, zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): String {
  val dateTime = java.time.Instant.ofEpochMilli(epochMillis).atZone(zone)
  return jalaliDate(dateTime.year, dateTime.monthValue, dateTime.dayOfMonth)
 }

 fun formatEpochMillisJalaliDateTime(epochMillis: Long, zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): String {
  val dateTime = java.time.Instant.ofEpochMilli(epochMillis).atZone(zone)
  return jalaliDateTime(dateTime.year, dateTime.monthValue, dateTime.dayOfMonth, dateTime.hour, dateTime.minute)
 }

}
