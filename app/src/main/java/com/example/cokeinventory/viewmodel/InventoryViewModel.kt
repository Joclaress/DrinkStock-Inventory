package com.example.cokeinventory.viewmodel

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.cokeinventory.model.CokeItem
import com.example.cokeinventory.model.SaleTransaction
import com.example.cokeinventory.util.SupabaseManager
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

val DEFAULT_EMPLOYEES = listOf("Ngelo", "Epoy", "Paul", "Jonard", "Ricky", "Owner")

val DEFAULT_STARTER_ITEMS = emptyList<CokeItem>()

data class InventoryUiState(
    val currentUser: FirebaseUser? = null,
    val isGuestMode: Boolean = false,
    val isLoggedIn: Boolean = false,
    val isLoading: Boolean = false,
    val authError: String? = null,
    val items: List<CokeItem> = emptyList(),
    val salesTransactions: List<SaleTransaction> = emptyList(),
    val isFirestoreActive: Boolean = false,
    val message: String? = null
) {
    val totalStockCount: Int get() = items.sumOf { it.stockQuantity }

    val totalProfit: Double
        get() {
            val profitFromSales = salesTransactions.sumOf { it.profitMade }
            val profitFromItems = items.sumOf { it.totalProfit }
            return maxOf(profitFromSales, profitFromItems)
        }

    val totalRevenue: Double
        get() {
            val revenueFromSales = salesTransactions.sumOf { it.totalRevenue }
            val revenueFromItems = items.sumOf { it.totalSalesRevenue }
            return maxOf(revenueFromSales, revenueFromItems)
        }

    val totalStockValue: Double get() = items.sumOf { it.stockValue }

    val totalUnitsSold: Int
        get() {
            val unitsFromSales = salesTransactions.sumOf { it.quantitySold }
            val unitsFromItems = items.sumOf { it.unitsSold }
            return maxOf(unitsFromSales, unitsFromItems)
        }
}

class InventoryViewModel : ViewModel() {

    private val _uiState = MutableStateFlow(InventoryUiState())
    val uiState: StateFlow<InventoryUiState> = _uiState.asStateFlow()

    private var auth: FirebaseAuth? = null

    init {
        try {
            auth = FirebaseAuth.getInstance()
            checkCurrentUser()
            loadDatabaseRecords()
        } catch (e: Exception) {
            Log.e("InventoryViewModel", "Init warning: ${e.localizedMessage}")
            loadDemoItems()
        }
    }

    private fun checkCurrentUser() {
        val user = auth?.currentUser
        if (user != null) {
            _uiState.update {
                it.copy(
                    currentUser = user,
                    isLoggedIn = true,
                    isGuestMode = user.isAnonymous
                )
            }
            loadDatabaseRecords()
        } else {
            loadDemoItems()
        }
    }

    private fun currentUserId(): String? = _uiState.value.currentUser?.email ?: _uiState.value.currentUser?.uid

    fun loadDatabaseRecords() {
        viewModelScope.launch {
            if (SupabaseManager.isConnected) {
                val userId = currentUserId()
                val supabaseItems = SupabaseManager.fetchInventoryItems(userId)
                val supabaseSales = SupabaseManager.fetchSalesTransactions(userId)

                _uiState.update { state ->
                    state.copy(
                        items = supabaseItems,
                        salesTransactions = supabaseSales,
                        isFirestoreActive = true
                    )
                }
            }
        }
    }

    fun login(email: String, pass: String) {
        if (email.isBlank() || pass.isBlank()) {
            _uiState.update { it.copy(authError = "Email and Password cannot be empty.") }
            return
        }

        _uiState.update { it.copy(isLoading = true, authError = null) }

        val authRef = auth
        if (authRef == null) {
            _uiState.update {
                it.copy(
                    isLoading = false,
                    isLoggedIn = true,
                    isGuestMode = true,
                    authError = null
                )
            }
            return
        }

        authRef.signInWithEmailAndPassword(email.trim(), pass)
            .addOnSuccessListener { result ->
                _uiState.update {
                    it.copy(
                        currentUser = result.user,
                        isLoggedIn = true,
                        isGuestMode = false,
                        isLoading = false,
                        authError = null
                    )
                }
                loadDatabaseRecords()
            }
            .addOnFailureListener { e ->
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        authError = e.localizedMessage ?: "Login failed. Please check your credentials."
                    )
                }
            }
    }

    fun signUp(email: String, pass: String) {
        if (email.isBlank() || pass.isBlank()) {
            _uiState.update { it.copy(authError = "Email and Password cannot be empty.") }
            return
        }
        if (pass.length < 6) {
            _uiState.update { it.copy(authError = "Password must be at least 6 characters.") }
            return
        }

        _uiState.update { it.copy(isLoading = true, authError = null) }

        val authRef = auth
        if (authRef == null) {
            _uiState.update {
                it.copy(
                    isLoading = false,
                    isLoggedIn = true,
                    isGuestMode = true
                )
            }
            return
        }

        authRef.createUserWithEmailAndPassword(email.trim(), pass)
            .addOnSuccessListener { result ->
                _uiState.update {
                    it.copy(
                        currentUser = result.user,
                        isLoggedIn = true,
                        isGuestMode = false,
                        isLoading = false,
                        authError = null
                    )
                }
                loadDatabaseRecords()
            }
            .addOnFailureListener { e ->
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        authError = e.localizedMessage ?: "Sign up failed."
                    )
                }
            }
    }

    fun loginAsGuest() {
        _uiState.update { it.copy(isLoading = true, authError = null) }

        val authRef = auth
        if (authRef != null) {
            authRef.signInAnonymously()
                .addOnSuccessListener { result ->
                    _uiState.update {
                        it.copy(
                            currentUser = result.user,
                            isLoggedIn = true,
                            isGuestMode = true,
                            isLoading = false
                        )
                    }
                    loadDatabaseRecords()
                }
                .addOnFailureListener {
                    _uiState.update {
                        it.copy(
                            isLoggedIn = true,
                            isGuestMode = true,
                            isLoading = false
                        )
                    }
                    if (_uiState.value.items.isEmpty()) loadDemoItems()
                }
        } else {
            _uiState.update {
                it.copy(
                    isLoggedIn = true,
                    isGuestMode = true,
                    isLoading = false
                )
            }
            if (_uiState.value.items.isEmpty()) loadDemoItems()
        }
    }

    fun signOut() {
        try {
            auth?.signOut()
        } catch (_: Exception) {}
        _uiState.update {
            InventoryUiState(
                isLoggedIn = false,
                isGuestMode = false,
                items = emptyList(),
                salesTransactions = emptyList()
            )
        }
    }

    fun clearAuthError() {
        _uiState.update { it.copy(authError = null) }
    }

    fun clearMessage() {
        _uiState.update { it.copy(message = null) }
    }

    private fun loadDemoItems() {
        _uiState.update { it.copy(items = DEFAULT_STARTER_ITEMS) }
    }

    fun addOrUpdateCokeItem(
        id: String? = null,
        name: String,
        category: String,
        stockQuantity: Int,
        costPrice: Double,
        sellingPrice: Double,
        addedByEmployee: String = "Ngelo",
        photoBase64: String? = null,
        unitsSold: Int = 0
    ) {
        if (name.isBlank()) {
            _uiState.update { it.copy(message = "Item name cannot be empty.") }
            return
        }

        val generatedId = if (id.isNullOrBlank()) System.currentTimeMillis().toString() else id
        val newItem = CokeItem(
            id = generatedId,
            name = name,
            category = category,
            stockQuantity = stockQuantity,
            costPrice = costPrice,
            sellingPrice = sellingPrice,
            unitsSold = unitsSold,
            photoBase64 = photoBase64,
            addedByEmployee = addedByEmployee
        )

        _uiState.update { state ->
            val currentList = state.items.toMutableList()
            val index = currentList.indexOfFirst { it.id == generatedId || it.name.equals(name, ignoreCase = true) }
            if (index != -1) {
                currentList[index] = newItem
            } else {
                currentList.add(newItem)
            }
            state.copy(
                items = currentList,
                message = if (id.isNullOrBlank()) "Added '$name'!" else "Updated '$name'!"
            )
        }

        viewModelScope.launch {
            val userId = currentUserId()
            SupabaseManager.upsertInventoryItem(newItem, userId)
        }
    }

    fun recordSale(
        item: CokeItem,
        quantitySold: Int,
        employeeName: String = "Ngelo",
        customerName: String = "",
        photoBase64: String? = null
    ) {
        if (quantitySold <= 0) return
        if (quantitySold > item.stockQuantity) {
            _uiState.update { it.copy(message = "Not enough stock available!") }
            return
        }

        val newStock = item.stockQuantity - quantitySold
        val newSold = item.unitsSold + quantitySold
        val profitMade = quantitySold * item.profitPerUnit
        val revenueMade = quantitySold * item.sellingPrice
        val cleanedNote = customerName.trim()
        val timestamp = System.currentTimeMillis()

        val newTransaction = SaleTransaction(
            id = timestamp.toString(),
            itemId = item.id,
            itemName = item.name,
            quantitySold = quantitySold,
            totalRevenue = revenueMade,
            profitMade = profitMade,
            employeeName = employeeName,
            customerName = cleanedNote,
            photoBase64 = photoBase64,
            timestamp = timestamp
        )

        val updatedItem = item.copy(stockQuantity = newStock, unitsSold = newSold)
        val noteInfo = if (cleanedNote.isNotBlank()) " ($cleanedNote)" else ""

        _uiState.update { state ->
            val updatedItems = state.items.map {
                if (it.id == item.id || (it.name.equals(item.name, ignoreCase = true) && item.id.isBlank())) {
                    updatedItem
                } else it
            }
            val updatedTransactions = (listOf(newTransaction) + state.salesTransactions).distinctBy { tx -> tx.id }
            state.copy(
                items = updatedItems,
                salesTransactions = updatedTransactions,
                message = "Recorded sale of $quantitySold unit(s)$noteInfo! Profit: ₱${String.format(java.util.Locale.US, "%.2f", profitMade)}"
            )
        }

        viewModelScope.launch {
            val userId = currentUserId()
            SupabaseManager.recordSaleTransaction(newTransaction, userId)
            SupabaseManager.upsertInventoryItem(updatedItem, userId)
        }
    }

    fun checkoutCart(
        cartItems: List<Pair<CokeItem, Int>>,
        employeeName: String,
        customerName: String = "",
        cashTendered: Double = 0.0
    ) {
        if (cartItems.isEmpty()) return
        val timestamp = System.currentTimeMillis()
        val userId = currentUserId()

        viewModelScope.launch {
            cartItems.forEach { (item, quantity) ->
                val newStock = (item.stockQuantity - quantity).coerceAtLeast(0)
                val newSold = item.unitsSold + quantity
                val profitMade = quantity * item.profitPerUnit
                val revenueMade = quantity * item.sellingPrice
                val cleanedNote = customerName.trim()

                val newTransaction = SaleTransaction(
                    id = "${timestamp}_${item.id}",
                    itemId = item.id,
                    itemName = item.name,
                    quantitySold = quantity,
                    totalRevenue = revenueMade,
                    profitMade = profitMade,
                    employeeName = employeeName,
                    customerName = cleanedNote,
                    timestamp = timestamp
                )
                val updatedItem = item.copy(stockQuantity = newStock, unitsSold = newSold)

                SupabaseManager.recordSaleTransaction(newTransaction, userId)
                SupabaseManager.upsertInventoryItem(updatedItem, userId)
            }
        }

        _uiState.update { state ->
            val currentItems = state.items.toMutableList()
            val newTransactions = state.salesTransactions.toMutableList()

            cartItems.forEach { (item, quantity) ->
                val idx = currentItems.indexOfFirst { it.id == item.id }
                if (idx != -1) {
                    val existing = currentItems[idx]
                    currentItems[idx] = existing.copy(
                        stockQuantity = (existing.stockQuantity - quantity).coerceAtLeast(0),
                        unitsSold = existing.unitsSold + quantity
                    )
                }
                val profitMade = quantity * item.profitPerUnit
                val revenueMade = quantity * item.sellingPrice
                newTransactions.add(0, SaleTransaction(
                    id = "${timestamp}_${item.id}",
                    itemId = item.id,
                    itemName = item.name,
                    quantitySold = quantity,
                    totalRevenue = revenueMade,
                    profitMade = profitMade,
                    employeeName = employeeName,
                    customerName = customerName.trim(),
                    timestamp = timestamp
                ))
            }

            val totalAmt = cartItems.sumOf { (item, qty) -> item.sellingPrice * qty }
            val change = (cashTendered - totalAmt).coerceAtLeast(0.0)
            val changeText = if (cashTendered > 0) " | Change: ₱${String.format(java.util.Locale.US, "%.2f", change)}" else ""

            state.copy(
                items = currentItems,
                salesTransactions = newTransactions,
                message = "POS Order Completed! Total: ₱${String.format(java.util.Locale.US, "%.2f", totalAmt)}$changeText"
            )
        }
    }

    fun updateSaleTransaction(
        transactionId: String,
        newItemName: String,
        newQuantitySold: Int,
        newTotalRevenue: Double,
        newProfitMade: Double,
        newEmployeeName: String,
        newCustomerName: String,
        newPhotoBase64: String?
    ) {
        _uiState.update { state ->
            val updatedSales = state.salesTransactions.map { tx ->
                if (tx.id == transactionId) {
                    tx.copy(
                        itemName = newItemName,
                        quantitySold = newQuantitySold,
                        totalRevenue = newTotalRevenue,
                        profitMade = newProfitMade,
                        employeeName = newEmployeeName,
                        customerName = newCustomerName,
                        photoBase64 = newPhotoBase64 ?: tx.photoBase64
                    )
                } else tx
            }
            state.copy(
                salesTransactions = updatedSales,
                message = "Updated sale details!"
            )
        }

        viewModelScope.launch {
            val userId = currentUserId()
            val updatedTx = SaleTransaction(
                id = transactionId,
                itemName = newItemName,
                quantitySold = newQuantitySold,
                totalRevenue = newTotalRevenue,
                profitMade = newProfitMade,
                employeeName = newEmployeeName,
                customerName = newCustomerName,
                photoBase64 = newPhotoBase64
            )
            SupabaseManager.recordSaleTransaction(updatedTx, userId)
        }
    }

    fun addStock(item: CokeItem, quantityToAdd: Int) {
        if (quantityToAdd <= 0) return
        val newStock = item.stockQuantity + quantityToAdd
        val updatedItem = item.copy(stockQuantity = newStock)

        _uiState.update { state ->
            val updatedList = state.items.map {
                if (it.id == item.id || (it.name == item.name && item.id.isBlank())) {
                    updatedItem
                } else it
            }
            state.copy(items = updatedList, message = "Added $quantityToAdd stock(s) to ${item.name}")
        }

        viewModelScope.launch {
            val userId = currentUserId()
            SupabaseManager.upsertInventoryItem(updatedItem, userId)
        }
    }

    fun deleteCokeItem(itemId: String) {
        _uiState.update { state ->
            val filtered = state.items.filterNot { it.id == itemId || it.name == itemId }
            state.copy(
                items = filtered,
                message = "Item deleted."
            )
        }
        viewModelScope.launch {
            val userId = currentUserId()
            SupabaseManager.deleteInventoryItem(itemId, userId)
        }
    }

    fun removeAllDefaultSampleItems() {
        // No-op
    }

    fun resetAllSalesAndProfits() {
        _uiState.update { state ->
            val resetList = state.items.map { it.copy(unitsSold = 0) }
            state.copy(
                items = resetList,
                salesTransactions = emptyList(),
                message = "Sales and profits have been reset to ₱0.00!"
            )
        }
    }
}
