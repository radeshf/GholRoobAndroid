package com.mrprojects.gholrob.view.main

import android.os.Bundle
import android.view.View
import androidx.lifecycle.lifecycleScope
import com.mrprojects.gholrob.R
import com.mrprojects.gholrob.databinding.MainFragmentBinding
import com.mrprojects.gholrob.helper.noInternetDialog
import com.mrprojects.gholrob.helper.openFragment
import com.mrprojects.gholrob.helper.openMarketRatePage
import com.mrprojects.gholrob.helper.openNextLevel
import com.mrprojects.gholrob.helper.payment.LifePacks
import com.mrprojects.gholrob.helper.setTime
import com.mrprojects.gholrob.helper.showSuccessDialog
import com.mrprojects.gholrob.helper.showUpdateDialog
import com.mrprojects.gholrob.helper.tapsell.TapSellHelper
import com.mrprojects.gholrob.helper.updateHearts
import com.mrprojects.gholrob.helper.warningDialog
import com.mrprojects.gholrob.model.User
import com.mrprojects.gholrob.model.events.OnProfileChanged
import com.mrprojects.gholrob.model.events.OnShowCoinShopCalled
import com.mrprojects.gholrob.model.events.OnShowLifeShopCalled
import com.mrprojects.gholrob.repository.Provider
import com.mrprojects.gholrob.view.dialogs.showBuyEnergyDialog
import com.mrprojects.gholrob.view.dialogs.showSettingsDialog
import com.mrprojects.gholrob.view.inventory.InventoryFragment
import com.mrprojects.gholrob.view.play.TutorialPlayFragment
import com.mrprojects.gholrob.view.play.history.HistoryFragment
import com.mrprojects.gholrob.view.profile.ProfileImageAdapter
import com.mrprojects.gholrob.view.profile.showProfileImageInfoDialog
import com.mrprojects.gholrob.view.profile.showProfileInfoDialog
import com.mrprojects.gholrob.view.rating.MainRatingFragment
import com.mrprojects.gholrob.view.tutorial.TutorialFragment
import com.mrprojects.gholrob.viewmodel.UserViewModel
import com.mrprojects.witk.helper.adplay.AdPlayHost
import com.mrprojects.witk.helper.adplay.PopupAdRenderer
import com.mrprojects.witk.helper.adplay.PopupButtonAdRenderer
import com.pulsesweeper.ui.PulseSweeperActivity
import ir.addata.adplay.presentation.AdCreativeView
import ir.addata.adplay.presentation.AdPresentationResult
import ir.radesh.basemodule.baseViews.BaseActivity
import ir.radesh.basemodule.baseViews.BaseFragment
import ir.radesh.basemodule.commons.convertMillisToHuman
import ir.radesh.basemodule.commons.goTo
import ir.radesh.basemodule.commons.initGrid
import ir.radesh.basemodule.commons.pulseAnimation
import ir.radesh.basemodule.commons.setEventBus
import ir.radesh.basemodule.commons.visibleByBoolean
import ir.radesh.basemodule.helper.PrefHelper
import kotlinx.coroutines.launch
import org.greenrobot.eventbus.Subscribe
import timber.log.Timber

class MainFragment : BaseFragment<MainFragmentBinding>(MainFragmentBinding::inflate) {
    private lateinit var userViewModel: UserViewModel
    private val adPlay get() = (requireActivity() as AdPlayHost).adPlay
    private var popupRenderer: PopupAdRenderer? = null
    private var buttonRenderer: PopupButtonAdRenderer? = null

    companion object {
        fun newInstance(): MainFragment {
            return MainFragment()
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        uiConfig()
        userConfig()
        clicks()
        login()
        setupPopupAds()

    }

    fun uiConfig(){
        binding.HeartsLayout.tvBonus.pulseAnimation()
        binding.tvInventoryBonus.pulseAnimation()
    }

    fun userConfig() {
        userViewModel = Provider.provideUserViewModel(this)
        userViewModel.loadUser()
        userViewModel.user.observe(viewLifecycleOwner) { user ->
            if (user != null) {
                binding.tvLifeCount.text = user.lives.toString()
                binding.tvCoins.text = user.coins.toString()
                Timber.e("observe: $user, user.canGetAnyBonus(): ${user.canGetAnyBonus()}, user.canGetBonusEnergy(): ${user.canGetBonusEnergy()}")

                binding.HeartsLayout.updateHearts(user, showAdd = true, showTimer = false)
                binding.tvStart.text = if (user.haveUnfinishedAttempt()) "ادامه" else "شروع"
                binding.profileLayout.tvUsername.text = user.name
                binding.profileLayout.ivProfileImage.setImageResource(user.getProfileResource())
                binding.tvInventoryBonus.visibleByBoolean(user.canGetAnyBonus())

            }
        }
        userViewModel.heartTimer.timer.observe(viewLifecycleOwner) { millis ->
            binding.HeartsLayout.lnrTimer.setTime(millis)
        }

    }

    private fun login() {
        Provider.provideApiHelper(this).login(
            {
                userViewModel.storeUser(it.data)
                if (it.data.newVersion?.isAvailable == true){
                    showUpdateDialog(it.data.newVersion)
                }

            }, { msg ->
                noInternetDialog(msg = msg) {
                    login()
                }
            })
    }



    private fun showBuyEnergy() {

        (requireActivity() as? BaseActivity<*>)?.showBuyEnergyDialog(userViewModel)


    }

    private fun clicks() {
        binding.brnPlay.setOnClickListener {
            if (!PrefHelper(requireContext()).isTutorialFinished){
                openFragment(TutorialPlayFragment.newInstance(1))
                return@setOnClickListener
            }
            if (userViewModel.user.value == null){
                noInternetDialog(msg = "اطلاعات حساب به درستی لود نشده است، مجددا تلاش نمایید") {
                    login()
                }
                return@setOnClickListener

            }
            val user = userViewModel.user.value!!
            if (user.haveUnfinishedAttempt()) {
                openNextLevel(user.unfinishedAttemptId!!, true)
            } else {
                Provider.provideApiHelper(this).createNewGame({
                    openNextLevel(it.id, true)
                }, {
                    showBuyEnergy()
                })
            }


        }
        binding.brnRating.setOnClickListener {
            openFragment(MainRatingFragment.newInstance())
        }
        binding.HeartsLayout.ivHeartAdd.setOnClickListener {
            showBuyEnergy()
        }

        binding.lnrCoin.setOnClickListener {
            postEvent(OnShowCoinShopCalled())
        }

        binding.lnrLife.setOnClickListener {
            postEvent(OnShowLifeShopCalled())
        }
        binding.lnrHistory.setOnClickListener {
            openFragment(HistoryFragment.newInstance())
        }

        binding.ivBox2.setOnClickListener {
            showSettingsDialog()
        }

        binding.profileLayout.root.setOnClickListener {
            val user = userViewModel.user.value!!
            showProfileInfoDialog(user, isSelf=true)
        }

        binding.lnrTutorial.setOnClickListener {
            openFragment(TutorialFragment.newInstance())
        }

        binding.lnrInventory.setOnClickListener {
            openFragment(InventoryFragment.newInstance())
        }

        binding.brnMinesweeper.setOnClickListener {
//            openFragment(MinesweeperFragment())
            goTo(PulseSweeperActivity::class.java, finish = false)
        }

    }

    fun addEnergyByAds() {
        val post = LifePacks.BUY_ONE_ENERGY.convertToItemPost()
        Provider.provideApiHelper(this).buyItem(post) {
            userViewModel.storeUser(it.data)
            showSuccessDialog(it.getMessage())
        }
    }

    override fun showMsg(s: String) {
        super.showMsg(s)
        warningDialog(s)
    }

    private fun setupPopupAds() {
        binding.layoutAdplay.btnDismiss.tvDismiss.text = getString(com.radesh.basemodule.R.string.close)
        val popup = PopupAdRenderer(
            overlay = binding.layoutAdplay.root,
            imageView = binding.layoutAdplay.ivImage,
            tvTitle = binding.layoutAdplay.tvTitle,
            tvDescription = binding.layoutAdplay.tvDescription,
            tvButton = binding.layoutAdplay.tvConfirmBtn,
            btnAction = binding.layoutAdplay.btnConfirm,
            closeButton = binding.layoutAdplay.btnDismiss.root,
            onVisibilityChanged = {  },
        ).also { popupRenderer = it }

        val button = PopupButtonAdRenderer(
            container = binding.popupButtonContainer,
            imageView = binding.popupButtonImage,
        ).also { buttonRenderer = it }


        val scope = viewLifecycleOwner.lifecycleScope
        scope.launch {
            val result = adPlay.showPopupButton(button, popup, scope = scope) { popupResult ->
                if (popupResult !is AdPresentationResult.Shown) popup.hide()
            }
            if (result !is AdPresentationResult.Shown) button.hide()
        }
    }

    public override fun onStart() {
        super.onStart()
        setEventBus(true)
    }

    public override fun onStop() {
        super.onStop()
        setEventBus(false)
    }

    @Subscribe
    fun onProfileChanged(event: OnProfileChanged) {
        login()
    }

    private fun mockUserState(remainingHearts: Long, secondsUntilReset: Long) {
        val currentUser = userViewModel.user.value ?: User()

        currentUser.apply {
            nextBonusHeartTime = secondsUntilReset
            fillAllEnergyPrice = "120"
            buyNewEnergyPrice = "450"
        }

        userViewModel.storeUser(currentUser)
    }



    override fun onDestroy() {
        super.onDestroy()
    }

}