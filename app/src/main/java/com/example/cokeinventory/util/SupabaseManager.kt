package com.example.cokeinventory.util

import android.util.Log
import com.example.cokeinventory.model.CokeItem
import com.example.cokeinventory.model.SaleTransaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

/**
 * Supabase PostgreSQL Database Connector for DrinkStock
 *
 * Connects DrinkStock directly to your Supabase PostgreSQL database via REST API.
 */
object SupabaseConfig {
    // Paste your Supabase Project URL & Anon Key from supabase.com Dashboard
    var SUPABASE_URL: String = "https://vuarxhpmvzsozduilkkd.supabase.co"
    var SUPABASE_ANON_KEY: String = "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJpc3MiOiJzdXBhYmFzZSIsInJlZiI6InZ1YXJ4aHBtdnpzb3pkdWlsa2tkIiwicm9sZSI6ImFub24iLCJpYXQiOjE3OTUyMTIyNTgsImV4cCI6MjExMDc4ODI1OH0.oRse1KPwxF3b9SDb82lrc742oDmDHgpzLFk6YyKhzqE"
}

object SupabaseManager {

    val isConnected: Boolean
        get() = SupabaseConfig.SUPABASE_URL.startsWith("https://") && 
                !SupabaseConfig.SUPABASE_URL.contains("your-project-id")

    private fun openConnection(endpoint: String, method: String): HttpURLConnection {
        val url = URL("${SupabaseConfig.SUPABASE_URL}/rest/v1/$endpoint")
        val conn = url.openConnection() as HttpURLConnection
        conn.requestMethod = method
        conn.setRequestProperty("apikey", SupabaseConfig.SUPABASE_ANON_KEY)
        conn.setRequestProperty("Authorization", "Bearer ${SupabaseConfig.SUPABASE_ANON_KEY}")
        conn.setRequestProperty("Content-Type", "application/json")
        conn.setRequestProperty("Prefer", "return=representation")
        conn.connectTimeout = 10000
        conn.readTimeout = 10000
        return conn
    }

    /**
     * Fetch softdrink inventory items from Supabase PostgreSQL table 'coke_inventory'
     * Filters by userId to ensure 1:1 private data per account.
     */
    suspend fun fetchInventoryItems(userId: String? = null): List<CokeItem> = withContext(Dispatchers.IO) {
        if (!isConnected) return@withContext emptyList()
        try {
            val endpoint = if (!userId.isNullBlink()) "coke_inventory?user_id=eq.$userId&select=*" else "coke_inventory?select=*"
            val conn = openConnection(endpoint, "GET")
            if (conn.responseCode == 200) {
                val reader = BufferedReader(InputStreamReader(conn.inputStream))
                val jsonString = reader.use { it.readText() }
                val jsonArray = JSONArray(jsonString)
                val list = mutableListOf<CokeItem>()
                for (i in 0 until jsonArray.length()) {
                    val obj = jsonArray.getJSONObject(i)
                    list.add(
                        CokeItem(
                            id = obj.optString("id", ""),
                            name = obj.optString("name", "Softdrink"),
                            category = obj.optString("category", "Can"),
                            stockQuantity = obj.optInt("stock_quantity", 0),
                            costPrice = obj.optDouble("cost_price", 0.0),
                            sellingPrice = obj.optDouble("selling_price", 0.0),
                            unitsSold = obj.optInt("units_sold", 0),
                            photoBase64 = if (obj.has("photo_base64") && !obj.isNull("photo_base64")) obj.getString("photo_base64") else null,
                            addedByEmployee = obj.optString("added_by_employee", "Owner")
                        )
                    )
                }
                return@withContext list
            }
        } catch (e: Exception) {
            Log.e("SupabaseManager", "Error fetching inventory from Supabase: ${e.localizedMessage}")
        }
        emptyList()
    }

    private fun String?.isNullBlink(): Boolean = this.isNullOrBlank() || this == "guest"

    /**
     * Insert or update a softdrink item in Supabase table 'coke_inventory'
     */
    suspend fun upsertInventoryItem(item: CokeItem, userId: String? = null): Boolean = withContext(Dispatchers.IO) {
        if (!isConnected) return@withContext false
        try {
            val conn = openConnection("coke_inventory", "POST")
            conn.setRequestProperty("Prefer", "resolution=merge-duplicates")
            conn.doOutput = true

            val jsonBody = JSONObject().apply {
                put("id", item.id.ifBlank { System.currentTimeMillis().toString() })
                put("name", item.name)
                put("category", item.category)
                put("stock_quantity", item.stockQuantity)
                put("cost_price", item.costPrice)
                put("selling_price", item.sellingPrice)
                put("units_sold", item.unitsSold)
                put("added_by_employee", item.addedByEmployee)
                if (!userId.isNullBlink()) put("user_id", userId)
                item.photoBase64?.let { put("photo_base64", it) }
            }

            conn.outputStream.use { os ->
                os.write(jsonBody.toString().toByteArray(Charsets.UTF_8))
            }
            val responseCode = conn.responseCode
            if (responseCode !in 200..299) {
                val err = conn.errorStream?.bufferedReader()?.use { it.readText() }
                Log.e("SupabaseManager", "upsertInventoryItem HTTP $responseCode: $err")
                return@withContext false
            }
            return@withContext true
        } catch (e: Exception) {
            Log.e("SupabaseManager", "Error upserting inventory to Supabase: ${e.localizedMessage}")
            false
        }
    }

    /**
     * Delete an inventory item from Supabase table 'coke_inventory'
     */
    suspend fun deleteInventoryItem(itemIdOrName: String, userId: String? = null): Boolean = withContext(Dispatchers.IO) {
        if (!isConnected || itemIdOrName.isBlank()) return@withContext false
        try {
            val userFilter = if (!userId.isNullBlink()) "&user_id=eq.$userId" else ""
            val endpoint = "coke_inventory?id=eq.$itemIdOrName$userFilter"
            val conn = openConnection(endpoint, "DELETE")
            if (conn.responseCode in 200..299) {
                return@withContext true
            } else {
                // Fallback delete by name
                val nameEndpoint = "coke_inventory?name=eq.$itemIdOrName$userFilter"
                val nameConn = openConnection(nameEndpoint, "DELETE")
                if (nameConn.responseCode in 200..299) return@withContext true
                val err = conn.errorStream?.bufferedReader()?.use { it.readText() }
                Log.e("SupabaseManager", "deleteInventoryItem HTTP ${conn.responseCode}: $err")
            }
            return@withContext false
        } catch (e: Exception) {
            Log.e("SupabaseManager", "Error deleting item from Supabase: ${e.localizedMessage}")
            false
        }
    }

    /**
     * Fetch sales transactions from Supabase table 'sales_transactions'
     * Filters by userId to ensure 1:1 private data per account.
     */
    suspend fun fetchSalesTransactions(userId: String? = null): List<SaleTransaction> = withContext(Dispatchers.IO) {
        if (!isConnected) return@withContext emptyList()
        try {
            val endpoint = if (!userId.isNullBlink()) "sales_transactions?user_id=eq.$userId&select=*&order=timestamp.desc" else "sales_transactions?select=*&order=timestamp.desc"
            val conn = openConnection(endpoint, "GET")
            if (conn.responseCode == 200) {
                val reader = BufferedReader(InputStreamReader(conn.inputStream))
                val jsonString = reader.use { it.readText() }
                val jsonArray = JSONArray(jsonString)
                val list = mutableListOf<SaleTransaction>()
                for (i in 0 until jsonArray.length()) {
                    val obj = jsonArray.getJSONObject(i)
                    list.add(
                        SaleTransaction(
                            id = obj.optString("id", ""),
                            itemId = obj.optString("item_id", ""),
                            itemName = obj.optString("item_name", ""),
                            quantitySold = obj.optInt("quantity_sold", 0),
                            totalRevenue = obj.optDouble("total_revenue", 0.0),
                            profitMade = obj.optDouble("profit_made", 0.0),
                            employeeName = obj.optString("employee_name", "Owner"),
                            customerName = obj.optString("customer_name", ""),
                            photoBase64 = if (obj.has("photo_base64") && !obj.isNull("photo_base64")) obj.getString("photo_base64") else null,
                            timestamp = obj.optLong("timestamp", System.currentTimeMillis())
                        )
                    )
                }
                return@withContext list
            } else {
                val err = conn.errorStream?.bufferedReader()?.use { it.readText() }
                Log.e("SupabaseManager", "fetchSalesTransactions HTTP ${conn.responseCode}: $err")
            }
        } catch (e: Exception) {
            Log.e("SupabaseManager", "Error fetching sales from Supabase: ${e.localizedMessage}")
        }
        emptyList()
    }

    /**
     * Record a sale transaction into Supabase table 'sales_transactions'
     */
    suspend fun recordSaleTransaction(tx: SaleTransaction, userId: String? = null): Boolean = withContext(Dispatchers.IO) {
        if (!isConnected) return@withContext false
        try {
            val conn = openConnection("sales_transactions", "POST")
            conn.doOutput = true

            val jsonBody = JSONObject().apply {
                put("id", tx.id.ifBlank { System.currentTimeMillis().toString() })
                put("item_id", tx.itemId)
                put("item_name", tx.itemName)
                put("quantity_sold", tx.quantitySold)
                put("total_revenue", tx.totalRevenue)
                put("profit_made", tx.profitMade)
                put("employee_name", tx.employeeName)
                put("customer_name", tx.customerName)
                put("timestamp", tx.timestamp)
                if (!userId.isNullBlink()) put("user_id", userId)
                tx.photoBase64?.let { put("photo_base64", it) }
            }

            conn.outputStream.use { os ->
                os.write(jsonBody.toString().toByteArray(Charsets.UTF_8))
            }
            val responseCode = conn.responseCode
            if (responseCode !in 200..299) {
                val err = conn.errorStream?.bufferedReader()?.use { it.readText() }
                Log.e("SupabaseManager", "recordSaleTransaction HTTP $responseCode: $err")
                return@withContext false
            }
            return@withContext true
        } catch (e: Exception) {
            Log.e("SupabaseManager", "Error recording sale to Supabase: ${e.localizedMessage}")
            false
        }
    }
}
