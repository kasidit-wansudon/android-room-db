package com.oakstack.roomdb.shop

import android.app.Application
import android.database.SQLException
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.oakstack.roomdb.OutOfStockException
import com.oakstack.roomdb.Product
import com.oakstack.roomdb.ProductDraft
import com.oakstack.roomdb.ProductFilter
import com.oakstack.roomdb.ProductGoneException
import com.oakstack.roomdb.RestoreException
import com.oakstack.roomdb.SkuTakenException
import java.io.IOException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class ShopViewModel(app: Application) : AndroidViewModel(app) {
    private val catalogue = (app as ShopApp).catalogue
    private val files = app.contentResolver

    val filter = MutableStateFlow(ProductFilter())

    /** Null until the first query is done. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val products = filter.flatMapLatest(catalogue::products).stateIn(viewModelScope, WHILE_VISIBLE, null)
    val categories = catalogue.categories().stateIn(viewModelScope, WHILE_VISIBLE, emptyList())

    val message = MutableStateFlow<String?>(null)

    fun changeFilter(change: ProductFilter.() -> ProductFilter) = filter.update(change)

    suspend fun product(id: Long): Product? = catalogue.product(id).first()

    fun changeStock(id: Long, by: Int) = act { catalogue.changeStock(id, by) }

    fun delete(id: Long) = act { catalogue.delete(id) }

    fun save(draft: ProductDraft, onSaved: () -> Unit) = act {
        catalogue.save(draft)
        onSaved()
    }

    fun backup(target: Uri) = act {
        val output = files.openOutputStream(target, "wt") ?: throw IOException("The file cannot be written")
        output.use { catalogue.backup(it) }
        message.value = "Backup written"
    }

    fun restore(source: Uri) = act {
        val input = files.openInputStream(source) ?: throw IOException("The file cannot be read")
        input.use { catalogue.restore(it) }
        filter.value = ProductFilter()
        message.value = "Backup restored"
    }

    private fun act(block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                block()
            } catch (e: OutOfStockException) {
                message.value = "Nothing left to take"
            } catch (e: SkuTakenException) {
                message.value = "Another product has the SKU ${e.sku}"
            } catch (e: ProductGoneException) {
                message.value = "This product was deleted"
            } catch (e: RestoreException) {
                message.value = e.message
            } catch (e: IOException) {
                message.value = e.message
            } catch (e: SQLException) {
                message.value = "The database cannot do this: ${e.message}" // for example when the disk is full
            }
        }
    }

    private companion object {
        val WHILE_VISIBLE = SharingStarted.WhileSubscribed(5_000)
    }
}
