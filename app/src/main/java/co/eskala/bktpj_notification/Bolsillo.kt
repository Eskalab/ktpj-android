package co.eskala.bktpj_notification

/** Una cuenta con saldo (débito) o deuda (crédito). El saldo lo calcula la base: igual en la web y la app. */
data class Bolsillo(
    val id: String,
    val name: String,
    val credit: Boolean,
    /** null = aún no pusiste el saldo de hoy. */
    val balance: Double?,
    val movements: Int,
    val openingAt: Long?,
)
