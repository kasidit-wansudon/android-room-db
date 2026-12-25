package com.oakstack.roomdb.shop

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.oakstack.roomdb.Category
import com.oakstack.roomdb.ProductFilter
import com.oakstack.roomdb.ProductSummary

private val LightColors = lightColorScheme(
    primary = Color(0xFF7A4B24), onPrimary = Color.White,
    primaryContainer = Color(0xFF7A4B24), onPrimaryContainer = Color.White,
    secondaryContainer = Color(0xFFF1DCC8), onSecondaryContainer = Color(0xFF3B2410),
    background = Color(0xFFFFFCF8), surface = Color(0xFFFFFCF8), surfaceContainer = Color(0xFFF6EFE7),
)
private val DarkColors = darkColorScheme(
    primary = Color(0xFFE5BF9A), onPrimary = Color(0xFF3B2410),
    primaryContainer = Color(0xFFE5BF9A), onPrimaryContainer = Color(0xFF3B2410),
    secondaryContainer = Color(0xFF55402E), onSecondaryContainer = Color(0xFFF1DCC8),
    background = Color(0xFF17130F), surface = Color(0xFF17130F), surfaceContainer = Color(0xFF241D17),
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            val colors = if (isSystemInDarkTheme()) DarkColors else LightColors
            MaterialTheme(colors) { ShopScreen() }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShopScreen(model: ShopViewModel = viewModel()) {
    val products by model.products.collectAsStateWithLifecycle()
    val categories by model.categories.collectAsStateWithLifecycle()
    val filter by model.filter.collectAsStateWithLifecycle()
    val message by model.message.collectAsStateWithLifecycle()
    // The id of the product in the form, 0 for a new one.
    var editing by rememberSaveable { mutableStateOf<Long?>(null) }

    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(message) {
        message?.let {
            snackbar.showSnackbar(it)
            model.message.value = null
        }
    }
    val backup = rememberLauncherForActivityResult(CreateDocument("application/vnd.sqlite3")) { it?.let(model::backup) }
    val restore = rememberLauncherForActivityResult(OpenDocument()) { it?.let(model::restore) }

    editing?.let { id ->
        ProductForm(id, categories, model, snackbar, onClose = { editing = null })
        return
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Stock") },
                actions = {
                    TextButton({ backup.launch("shop-backup.db") }) { Text("Back up") }
                    TextButton({ restore.launch(arrayOf("*/*")) }) { Text("Restore") }
                },
            )
        },
        floatingActionButton = { ExtendedFloatingActionButton({ editing = 0 }) { Text("New product") } },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { insets ->
        Column(Modifier.padding(insets)) {
            Filters(filter, categories, model::changeFilter)
            HorizontalDivider()
            when (products?.size) {
                null -> {}
                0 -> Text("No product fits", Modifier.fillMaxWidth().padding(48.dp), textAlign = TextAlign.Center)
                else -> LazyColumn(contentPadding = PaddingValues(bottom = 96.dp)) {
                    items(products.orEmpty(), key = { it.id }) { product ->
                        ProductLine(product, onClick = { editing = product.id }, onStock = { model.changeStock(product.id, it) })
                        HorizontalDivider()
                    }
                }
            }
        }
    }
}

@Composable
private fun Filters(filter: ProductFilter, categories: List<Category>, change: (ProductFilter.() -> ProductFilter) -> Unit) {
    // The field keeps its own text: going through a StateFlow would lose letters while typing fast.
    var text by rememberSaveable { mutableStateOf(filter.text) }
    LaunchedEffect(filter.text) { if (filter.text.isEmpty()) text = "" }
    OutlinedTextField(
        text,
        { text = it; change { copy(text = it) } },
        Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        label = { Text("Name, SKU or description") },
        singleLine = true,
    )
    Row(
        Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
        Arrangement.spacedBy(8.dp),
    ) {
        FilterChip(filter.lowStockOnly, { change { copy(lowStockOnly = !lowStockOnly) } }, { Text("Low stock") })
        categories.forEach { category ->
            val chosen = filter.categoryId == category.id
            FilterChip(
                chosen,
                { change { copy(categoryId = category.id.takeUnless { chosen }) } },
                { Text("${category.name} ${category.products}") },
            )
        }
    }
}

@Composable
private fun ProductLine(product: ProductSummary, onClick: () -> Unit, onStock: (Int) -> Unit) {
    Row(
        Modifier.clickable(onClick = onClick).padding(start = 16.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(product.name, style = MaterialTheme.typography.bodyLarge)
            Text(
                listOfNotNull(product.sku, "฿${product.price}", product.category).joinToString("  ·  "),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        TextButton({ onStock(-1) }, Modifier.semantics { contentDescription = "Take one ${product.name}" }) { Text("−", style = MaterialTheme.typography.titleLarge) }
        Text(
            "${product.stock}",
            Modifier.widthIn(min = 28.dp),
            color = if (product.isLow) MaterialTheme.colorScheme.error else Color.Unspecified,
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.titleMedium,
        )
        TextButton({ onStock(1) }, Modifier.semantics { contentDescription = "Add one ${product.name}" }) { Text("+", style = MaterialTheme.typography.titleLarge) }
    }
}
