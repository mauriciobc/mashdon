package org.joinmastodon.android.ui.displayitems;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.TextView;

import org.joinmastodon.android.R;
import org.joinmastodon.android.fragments.BaseStatusListFragment;
import org.joinmastodon.android.model.Quote;
import org.joinmastodon.android.ui.M3AlertDialogBuilder;

import me.grishka.appkit.utils.V;

public class QuoteErrorStatusDisplayItem extends StatusDisplayItem{
	private final Quote quote;

	public QuoteErrorStatusDisplayItem(String parentID, BaseStatusListFragment<?> parentFragment, Quote quote){
		super(parentID, parentFragment);
		this.quote=quote;
	}

	@Override
	public Type getType(){
		return Type.QUOTE_ERROR;
	}

	public Quote.State getState(){
		return quote!=null ? quote.state : Quote.State.UNAUTHORIZED;
	}

	public static class Holder extends StatusDisplayItem.Holder<QuoteErrorStatusDisplayItem>{
		private final TextView text;
		private final Button learnMore;

		public Holder(Context context, ViewGroup parent){
			super(context, R.layout.display_item_quote_error, parent);
			text=findViewById(R.id.text);
			learnMore=findViewById(R.id.btn_learn_more);
		}

		@Override
		public void onBind(QuoteErrorStatusDisplayItem item){
			int startPadding=item.inset ? V.dp(16) : V.dp(64);
			itemView.setPaddingRelative(startPadding, V.dp(8), itemView.getPaddingEnd(), itemView.getPaddingBottom());

			Quote.State state=item.getState();
			if(state==Quote.State.PENDING){
				text.setText(R.string.quote_post_pending);
				learnMore.setVisibility(View.VISIBLE);
				learnMore.setOnClickListener(v->
						new M3AlertDialogBuilder(v.getContext())
								.setTitle(R.string.quote_post_pending)
								.setMessage(R.string.quote_post_pending_explanation)
								.setPositiveButton(R.string.got_it, null)
								.show());
			}else{
				text.setText(R.string.quote_post_unavailable);
				learnMore.setVisibility(View.GONE);
				learnMore.setOnClickListener(null);
			}
		}

		@Override
		public void onClick(){
			// prevent navigation when quote is unavailable
		}
	}
}

