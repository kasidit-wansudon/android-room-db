package com.oakstack.roomdb.shop

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.oakstack.roomdb.Category
import com.oakstack.roomdb.Money
import com.oakstack.roomdb.ProductDraft

/** Adds a product ([id] 0) or changes one. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProductForm(id: Long, categories: List<Category>, model: ShopViewModel, snackbar: SnackbarHostState, onClose: () -> Unit) {
    var loaded by rememberSaveable { mutableStateOf(id == 0L) }
    var name by rememberSaveable { mutableStateOf("") }
    var sku by rememberSaveable { mutableStateOf("") }
    var price by rememberSaveable { mutableStateOf("") }
    var lowStockAt by rememberSaveable { mutableStateOf("0") }
    var stock by rememberSaveable { mutableStateOf("0") }
    var description by rememberSaveable { mutableStateOf("") }
    var tags by rememberSaveable { mutableStateOf("") }
    var categoryId by rememberSaveable { mutableStateOf<Long?>(null) }

    LaunchedEffect(id) {
        if (loaded) return@LaunchedEffect
        val product = model.product(id) ?: return@LaunchedEffect onClose()
        name = product.name
        sku = product.sku
        price = product.price.toString()
        lowStockAt = product.lowStockAt.toString()
        description = product.description.orEmpty()
        tags = product.tags.joinToString(", ")
        categoryId = product.categoryId
        loaded = true
    }

    val amount = Money.parse(price)?.takeIf { it.minorUnits >= 0 }
    val limit = lowStockAt.toIntOrNull()?.takeIf { it >= 0 }
    val opening = stock.toIntOrNull()?.takeIf { it >= 0 }
    val complete = loaded && name.isNotBlank() && sku.isNotBlank() && amount != null && limit != null && opening != null

    BackHandler(onBack = onClose)
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (id == 0L) "New product" else "Change product") },
                navigationIcon = { TextButton(onClose) { Text("Cancel") } },
                actions = {
                    TextButton(
                        onClick = {
                            val draft = ProductDraft(
                                sku, name, amount!!, id, description, limit!!, categoryId, tags.split(",").toSet(), opening!!,
                            )
                            model.save(draft, onSaved = onClose)
                        },
                        enabled = complete,
                    ) { Text("Save") }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { insets ->
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(insets).imePadding().padding(16.dp),
            Arrangement.spacedBy(8.dp),
        ) {
            Field("Name", name) { name = it }
            Field("SKU", sku) { sku = it }
            Field("Price", price, KeyboardType.Decimal, wrong = price.isNotEmpty() && amount == null) { price = it }
            if (id == 0L) Field("In stock", stock, KeyboardType.Number, wrong = opening == null) { stock = it }
            Field("Order again at", lowStockAt, KeyboardType.Number, wrong = limit == null) { lowStockAt = it }
            Field("Description", description) { description = it }
            Field("Tags, separated by commas", tags) { tags = it }
            Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                categories.forEach { category ->
                    val chosen = categoryId == category.id
                    FilterChip(chosen, { categoryId = category.id.takeUnless { chosen } }, { Text(category.name) })
                }
            }
            if (id != 0L) TextButton({ model.delete(id); onClose() }) { Text("Delete product") }
        }
    }
}

@Composable
private fun Field(
    label: String, value: String, keyboard: KeyboardType = KeyboardType.Text, wrong: Boolean = false, onChange: (String) -> Unit,
) = OutlinedTextField(
    value, onChange, Modifier.fillMaxWidth(),
    label = { Text(label) }, isError = wrong, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = keyboard),
)
