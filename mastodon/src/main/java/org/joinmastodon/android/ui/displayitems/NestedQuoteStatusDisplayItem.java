package org.joinmastodon.android.ui.displayitems;

import android.content.Context;
import android.text.TextUtils;
import android.view.ViewGroup;
import android.widget.TextView;

import org.joinmastodon.android.R;
import org.joinmastodon.android.fragments.BaseStatusListFragment;
import org.joinmastodon.android.model.Quote;
import org.joinmastodon.android.model.Status;
import org.joinmastodon.android.ui.OutlineProviders;

import me.grishka.appkit.utils.V;

public class NestedQuoteStatusDisplayItem extends StatusDisplayItem{
	public final Quote quote;
	private final String accountID;

	public NestedQuoteStatusDisplayItem(String parentID, BaseStatusListFragment<?> parentFragment, Quote quote, String accountID){
		super(parentID, parentFragment);
		this.quote=quote;
		this.accountID=accountID;
		if(quote!=null && quote.quotedStatus!=null){
			this.status=quote.quotedStatus;
			this.isForQuote=true;
		}
	}

	@Override
	public Type getType(){
		return Type.NESTED_QUOTE;
	}

	public Status getQuotedStatus(){
		return quote!=null ? quote.quotedStatus : null;
	}

	public String getAccountID(){
		return accountID;
	}

	public static class Holder extends StatusDisplayItem.Holder<NestedQuoteStatusDisplayItem>{
		private final TextView text;

		public Holder(Context context, ViewGroup parent){
			super(context, R.layout.display_item_nested_quote, parent);
			text=findViewById(R.id.text);
			text.setOutlineProvider(OutlineProviders.roundedRect(8));
			text.setClipToOutline(true);
		}

		@Override
		public void onBind(NestedQuoteStatusDisplayItem item){
			int startPadding=item.inset ? V.dp(16) : V.dp(64);
			itemView.setPaddingRelative(startPadding, V.dp(8), itemView.getPaddingEnd(), itemView.getPaddingBottom());

			Status quotedStatus=item.getQuotedStatus();
			if(quotedStatus!=null && quotedStatus.account!=null){
				String displayName=quotedStatus.account.getDisplayName();
				if(TextUtils.isEmpty(displayName))
					displayName=quotedStatus.account.acct;
				text.setText(text.getContext().getString(R.string.nested_quote, displayName));
			}else if(item.quote!=null){
				switch(item.quote.state){
					case ACCEPTED -> text.setText(R.string.loading);
					case PENDING -> text.setText(R.string.quote_post_pending);
					default -> text.setText(R.string.quote_post_unavailable);
				}
			}else{
				text.setText(R.string.quote_post_unavailable);
			}
		}
	}
}

