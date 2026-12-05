package com.mrprojects.gholrob.model

import androidx.room.Entity
import androidx.room.Ignore
import androidx.room.PrimaryKey
import com.google.gson.annotations.SerializedName
import com.mrprojects.gholrob.view.profile.AvatarMapper
import com.mrprojects.gholrob.view.profile.ProfileImage

@Entity(tableName = "user")
class User {
    @PrimaryKey
    @SerializedName("id") var id: Int = 0
    @SerializedName("unfinished_attempt_id") var unfinishedAttemptId: Int? = null
    @SerializedName("username") var username: String = ""
    @SerializedName("mobile") var mobile: String? = ""
    @SerializedName("name") var name: String = ""

    @SerializedName("badge") var badge: String? = ""
    @SerializedName("bio") var bio: String? = ""
    @SerializedName("profile_image") var profileImage: String? = ""
    @SerializedName("total_games") var totalGames: String? = ""
    @SerializedName("total_wins") var totalWins: String? = ""
    @SerializedName("total_kills") var totalKills: String? = ""
    @SerializedName("max_hearts") var maxHearts: Int = 3
    @SerializedName("current_hearts") var currentHearts: Int = 3
    @SerializedName("next_heart_time") var nextHeartTime: Long = 0
    @SerializedName("next_heart_time_v2") var nextHeartTimeV2: Long = 0
    @SerializedName("heart_refill_interval") var heartRefillInterval: Long = 0

    @SerializedName("bonus_heart_remaining") var bonusHeartRemaining: Long = 0
    @SerializedName("next_bonus_heart_time") var nextBonusHeartTime: Long = 0

    @SerializedName("next_bonus_coin_time") var nextBonusCoinTime: Long = 0
    @SerializedName("next_bonus_eye_time") var nextBonusEyeTime: Long = 0
    @SerializedName("next_bonus_shield_time") var nextBonusShieldTime: Long = 0

    @SerializedName("lives") var lives: Int = 0
    @SerializedName("coins") var coins: Int = 0
    @SerializedName("eyes") var eyes: Int = 0
    @SerializedName("shields") var shields: Int = 0
    @SerializedName("fill_all_energy_price") var fillAllEnergyPrice: String? = ""
    @SerializedName("energy_refill_interval") var energyRefillInterval: Int = 0
    @SerializedName("buy_new_energy_price") var buyNewEnergyPrice: String? = ""

    @SerializedName("purchased_items")
    var purchasedItems: List<String> = emptyList()

    @Ignore
    @SerializedName("new_version") var newVersion: NewVersion? = null

    @Ignore
    @SerializedName("-O8w9,_s6+^i-O8w9,_s6+^i") var userHash: String = ""

    constructor(){

    }

    constructor(username: String) {
        this.id = 1
        this.username = username
        this.name = ""
        this.maxHearts = 3
        this.currentHearts = 3
        this.nextHeartTime = 0
        this.coins = 500
    }

    fun nextHeartTimeMillis() = nextHeartTime
    fun haveUnfinishedAttempt() = unfinishedAttemptId != null && unfinishedAttemptId != 0
    fun haveLife() = lives > 0
    fun isFullCharge() = this.currentHearts >= this.maxHearts

    fun getProfileResource(): Int {
        return AvatarMapper.getResourceId(this.profileImage)
    }

    fun canGetBonusEnergy(): Boolean {
        return this.nextBonusHeartTime <= 0 && !this.isFullCharge()
    }

    fun canGetBonusCoin(): Boolean {
        return this.nextBonusCoinTime <= 0
    }

    fun canGetBonusEye(): Boolean {
        return this.nextBonusEyeTime <= 0
    }

    fun canGetBonusShield(): Boolean {
        return this.nextBonusShieldTime <= 0
    }

    fun canGetAnyBonus(): Boolean {
        return this.canGetBonusEnergy() || this.canGetBonusEye() || this.canGetBonusShield() || this.canGetBonusCoin()
    }

    fun hasPurchasedProfile(item: ProfileImage): Boolean {
        if (item.price <= 0) return true
        return purchasedItems.contains(item.image)
    }

    override fun toString() = "User($id, $username, $name, $profileImage)"
}