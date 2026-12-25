package com.oakstack.roomdb.shop

import android.app.Application
import com.oakstack.roomdb.Catalogue

class ShopApp : Application() {
    /** One for the whole process. */
    val catalogue by lazy { Catalogue(this, seedAsset = "seed.db") }
}
