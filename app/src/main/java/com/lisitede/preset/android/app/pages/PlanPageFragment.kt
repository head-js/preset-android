package com.lisitede.preset.android.app.pages

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.Fragment
import com.lisitede.preset.android.app.PageRouter
import com.lisitede.preset.android.app.R
import com.therouter.router.Route

@Route(path = "/plan/plan")
class PlanPageFragment : Fragment() {

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View = inflater.inflate(R.layout.page_plan, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        ViewCompat.setOnApplyWindowInsetsListener(view) { root, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            root.setPadding(systemBars.left, systemBars.top, systemBars.right, 0)
            insets
        }

        view.findViewById<Button>(R.id.goToProfileButton).setOnClickListener {
            PageRouter.navigateAndFinish(requireActivity(), "/main/profile")
        }
    }
}
