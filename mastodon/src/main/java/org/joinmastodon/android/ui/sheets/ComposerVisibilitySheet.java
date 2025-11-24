package org.joinmastodon.android.ui.sheets;

import android.content.Context;
import android.graphics.drawable.ColorDrawable;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.AdapterView;
import android.widget.Button;
import android.widget.Spinner;
import android.widget.TextView;

import androidx.annotation.NonNull;

import org.joinmastodon.android.R;
import org.joinmastodon.android.api.session.AccountSessionManager;
import org.joinmastodon.android.model.StatusPrivacy;
import org.joinmastodon.android.model.StatusQuotePolicy;
import org.joinmastodon.android.model.viewmodel.ListItem;
import org.joinmastodon.android.ui.HintTextAccessibilityDelegate;
import org.joinmastodon.android.ui.adapters.GenericListItemsAdapter;
import org.joinmastodon.android.ui.adapters.SpinnerListItemsAdapter;
import org.joinmastodon.android.ui.utils.UiUtils;
import org.joinmastodon.android.ui.views.FloatingHintEditTextLayout;

import java.util.ArrayList;

import me.grishka.appkit.utils.V;
import me.grishka.appkit.views.BottomSheet;

public class ComposerVisibilitySheet extends BottomSheet{
	private final Spinner visibilitySpinner;
	private final Spinner quotePolicySpinner;
	private final FloatingHintEditTextLayout visibilitySpinnerLayout;
	private final FloatingHintEditTextLayout quotePolicySpinnerLayout;
	private StatusQuotePolicy userSelectedPolicy;
	private final Listener listener;
	private ArrayList<ListItem<StatusQuotePolicy>> quotePolicyItems;

	public ComposerVisibilitySheet(@NonNull Context context,
								   StatusPrivacy defaultVisibility,
								   StatusQuotePolicy defaultPolicy,
								   boolean canChangeVisibility,
								   boolean showQuoteWarning,
								   StatusPrivacy maxVisibility,
								   String accountID,
								   Listener listener){
		super(context);
		View content=context.getSystemService(LayoutInflater.class).inflate(R.layout.sheet_compose_visibility, null);
		setContentView(content);
		setNavigationBarBackground(new ColorDrawable(UiUtils.alphaBlendColors(
				UiUtils.getThemeColor(context, R.attr.colorM3Surface),
				UiUtils.getThemeColor(context, R.attr.colorM3Primary),
				0.05f
		)), !UiUtils.isDarkTheme());

		TextView subtitle=findViewById(R.id.subtitle);
		subtitle.setText(context.getString(R.string.compose_visibility_explanation, AccountSessionManager.get(accountID).getFullUsername()));

		Button cancelBtn=findViewById(R.id.cancel);
		Button saveBtn=findViewById(R.id.save);
		cancelBtn.setOnClickListener(v->dismiss());

		userSelectedPolicy=defaultPolicy;
		this.listener=listener;

		visibilitySpinnerLayout=findViewById(R.id.visibility_spinner_wrap);
		visibilitySpinner=findViewById(R.id.visibility_spinner);
		ArrayList<ListItem<StatusPrivacy>> items=new ArrayList<>();
		if(!maxVisibility.isLessVisibleThan(StatusPrivacy.PUBLIC))
			items.add(new ListItem<>(context.getString(R.string.visibility_public), context.getString(R.string.visibility_subtitle_public), R.drawable.ic_fluent_earth_20_regular, null, StatusPrivacy.PUBLIC, 0, false));
		if(!maxVisibility.isLessVisibleThan(StatusPrivacy.UNLISTED))
			items.add(new ListItem<>(context.getString(R.string.visibility_unlisted), context.getString(R.string.visibility_subtitle_unlisted), R.drawable.ic_fluent_lock_open_20_regular, null, StatusPrivacy.UNLISTED, 0, false));
		items.add(new ListItem<>(context.getString(R.string.visibility_followers_only), context.getString(R.string.visibility_subtitle_followers), R.drawable.ic_fluent_lock_closed_20_regular, null, StatusPrivacy.PRIVATE, 0, false));
		items.add(new ListItem<>(context.getString(R.string.visibility_private), context.getString(R.string.visibility_subtitle_private), R.drawable.ic_fluent_mention_20_regular, null, StatusPrivacy.DIRECT, 0, false));
		for(ListItem<?> item:items)
			item.isEnabled=true;
		visibilitySpinner.setAdapter(new SpinnerListItemsAdapter<>(new GenericListItemsAdapter<>(items)));
		ViewGroup.MarginLayoutParams llp=(ViewGroup.MarginLayoutParams) visibilitySpinnerLayout.getLabel().getLayoutParams();
		llp.setMarginStart(llp.getMarginStart()+V.dp(16));
		
		// Validar e limitar defaultVisibility antes do loop
		StatusPrivacy clampedVisibility = defaultVisibility;
		
		// Se defaultVisibility for mais visível que maxVisibility, ajustar para maxVisibility
		if (!defaultVisibility.isLessVisibleThan(maxVisibility)) {
			clampedVisibility = maxVisibility;
		}
		
		// Se defaultVisibility for LOCAL ou outro valor não suportado, ajustar para um valor válido
		if (clampedVisibility == StatusPrivacy.LOCAL) {
			// LOCAL não está na lista, usar maxVisibility se permitido, senão PRIVATE (sempre disponível)
			clampedVisibility = !maxVisibility.isLessVisibleThan(StatusPrivacy.PRIVATE) 
				? maxVisibility 
				: StatusPrivacy.PRIVATE;
		}
		
		// Buscar correspondência na lista e definir seleção
		int selectedIndex = 0; // fallback seguro
		for(int i=0; i<items.size(); i++){
			if(items.get(i).parentObject == clampedVisibility){
				selectedIndex = i;
				break;
			}
		}
		visibilitySpinner.setSelection(selectedIndex);

		if(!canChangeVisibility){
			visibilitySpinner.setEnabled(false);
			visibilitySpinnerLayout.setAlpha(0.5f);
		}

		quotePolicySpinnerLayout=findViewById(R.id.quote_policy_spinner_wrap);
		quotePolicySpinner=findViewById(R.id.quote_policy_spinner);
		quotePolicyItems=new ArrayList<>();
		quotePolicyItems.add(new ListItem<>(context.getString(R.string.quote_policy_public), null, 0, null, StatusQuotePolicy.PUBLIC, 0, false));
		quotePolicyItems.add(new ListItem<>(context.getString(R.string.quote_policy_followers), null, 0, null, StatusQuotePolicy.FOLLOWERS, 0, false));
		quotePolicyItems.add(new ListItem<>(context.getString(R.string.quote_policy_nobody), null, 0, null, StatusQuotePolicy.NOBODY, 0, false));
		for(ListItem<?> item:quotePolicyItems)
			item.isEnabled=true;
		quotePolicySpinner.setAdapter(new SpinnerListItemsAdapter<>(new GenericListItemsAdapter<>(quotePolicyItems)));
		llp=(ViewGroup.MarginLayoutParams) quotePolicySpinnerLayout.getLabel().getLayoutParams();
		llp.setMarginStart(llp.getMarginStart()+V.dp(16));
		
		// Definir seleção inicial baseada no defaultPolicy
		int defaultPolicyIndex=findQuotePolicyIndex(defaultPolicy);
		quotePolicySpinner.setSelection(defaultPolicyIndex);

		View banner=findViewById(R.id.banner);
		banner.setVisibility(View.GONE);
		if(showQuoteWarning){
			banner.findViewById(R.id.icon).setVisibility(View.GONE);
			banner.findViewById(R.id.button).setVisibility(View.GONE);
			banner.findViewById(R.id.button2).setVisibility(View.GONE);
			TextView title=banner.findViewById(R.id.title);
			TextView text=banner.findViewById(R.id.text);
			title.setText(R.string.cant_quote_in_private_title);
			title.setSingleLine(false);
			title.getLayoutParams().height=ViewGroup.LayoutParams.WRAP_CONTENT;
			text.setText(R.string.cant_quote_in_private);
		}

		visibilitySpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){
			@Override
			public void onItemSelected(AdapterView<?> parent, View view, int position, long id){
				StatusPrivacy privacy=items.get(position).parentObject;
				updateQuotePolicyForVisibility(privacy);
				if(showQuoteWarning)
					banner.setVisibility(privacy==StatusPrivacy.DIRECT ? View.VISIBLE : View.GONE);
			}

			@Override
			public void onNothingSelected(AdapterView<?> parent){

			}
		});

		saveBtn.setOnClickListener(v->{
			StatusPrivacy privacy=items.get(visibilitySpinner.getSelectedItemPosition()).parentObject;
			StatusQuotePolicy policy=quotePolicyItems.get(quotePolicySpinner.getSelectedItemPosition()).parentObject;
			if(listener!=null && listener.onSelected(this, privacy, policy)){
				dismiss();
			}
		});

		updateQuotePolicyForVisibility(clampedVisibility);

		visibilitySpinner.setAccessibilityDelegate(new HintTextAccessibilityDelegate(R.string.compose_visibility));
		quotePolicySpinner.setAccessibilityDelegate(new HintTextAccessibilityDelegate(R.string.compose_quote_policy));
	}

	@Override
	protected void onCreate(Bundle savedInstanceState){
		super.onCreate(savedInstanceState);
		getWindow().addFlags(WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM);
	}

	private void updateQuotePolicyForVisibility(StatusPrivacy visibility){
		switch(visibility){
			case PUBLIC, UNLISTED, LOCAL -> {
				quotePolicySpinner.setEnabled(true);
				int index=findQuotePolicyIndex(userSelectedPolicy);
				quotePolicySpinner.setSelection(index);
				quotePolicySpinnerLayout.setAlpha(1f);
			}
			case PRIVATE, DIRECT -> {
				quotePolicySpinner.setEnabled(false);
				userSelectedPolicy=quotePolicyItems.get(quotePolicySpinner.getSelectedItemPosition()).parentObject;
				int nobodyIndex=findQuotePolicyIndex(StatusQuotePolicy.NOBODY);
				quotePolicySpinner.setSelection(nobodyIndex);
				quotePolicySpinnerLayout.setAlpha(0.5f);
			}
			default -> {
				// Fallback defensivo para valores inesperados
				quotePolicySpinner.setEnabled(true);
				int index=findQuotePolicyIndex(userSelectedPolicy != null ? userSelectedPolicy : StatusQuotePolicy.PUBLIC);
				quotePolicySpinner.setSelection(index);
				quotePolicySpinnerLayout.setAlpha(1f);
			}
		}
	}
	
	private int findQuotePolicyIndex(StatusQuotePolicy policy){
		for(int i=0; i<quotePolicyItems.size(); i++){
			if(quotePolicyItems.get(i).parentObject==policy){
				return i;
			}
		}
		return 0; // fallback seguro
	}

	public interface Listener{
		boolean onSelected(ComposerVisibilitySheet sheet, StatusPrivacy visibility, StatusQuotePolicy policy);
	}
}

