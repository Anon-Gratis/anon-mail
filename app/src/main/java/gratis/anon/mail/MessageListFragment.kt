package gratis.anon.mail

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MessageListFragment : Fragment() {

    private val scope = CoroutineScope(Dispatchers.Main)
    private lateinit var folder: String
    private lateinit var recycler: RecyclerView
    private lateinit var empty: TextView
    private lateinit var loadingContainer: View
    private val adapter = MessageAdapter(::onClick)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        folder = arguments?.getString(ARG_FOLDER) ?: "INBOX"
    }

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, saved: Bundle?
    ): View = inflater.inflate(R.layout.fragment_message_list, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        view.findViewById<TextView>(R.id.folderTitle).text = "// $folder"
        recycler = view.findViewById(R.id.recycler)
        empty = view.findViewById(R.id.empty)
        loadingContainer = view.findViewById(R.id.loadingContainer)
        recycler.layoutManager = LinearLayoutManager(requireContext())
        recycler.adapter = adapter
        refresh()
    }

    private fun refresh() {
        val account = (requireActivity() as MainActivity).accountStore.load() ?: return
        status("fetching $folder…")
        loadingContainer.visibility = View.VISIBLE
        empty.visibility = View.GONE
        recycler.visibility = View.GONE
        scope.launch {
            try {
                val msgs = withContext(Dispatchers.IO) {
                    MailClient(account).listMessages(folder, 50)
                }
                adapter.submit(msgs)
                loadingContainer.visibility = View.GONE
                empty.visibility = if (msgs.isEmpty()) View.VISIBLE else View.GONE
                recycler.visibility = if (msgs.isEmpty()) View.GONE else View.VISIBLE
                status("> ${msgs.size} message(s)")
            } catch (t: Throwable) {
                loadingContainer.visibility = View.GONE
                status("ERROR: ${t.message}")
            }
        }
    }

    private fun onClick(msg: MailClient.MessageHeader) {
        (requireActivity() as MainActivity).pushFragment(
            MessageViewFragment.newInstance(msg.folder, msg.uid)
        )
    }

    private fun status(msg: String) = (requireActivity() as MainActivity).setStatus(msg)

    companion object {
        private const val ARG_FOLDER = "folder"
        fun newInstance(folder: String): MessageListFragment = MessageListFragment().apply {
            arguments = Bundle().apply { putString(ARG_FOLDER, folder) }
        }
    }
}

private class MessageAdapter(
    private val onClick: (MailClient.MessageHeader) -> Unit
) : RecyclerView.Adapter<MessageAdapter.VH>() {

    private val items = mutableListOf<MailClient.MessageHeader>()

    fun submit(list: List<MailClient.MessageHeader>) {
        items.clear(); items.addAll(list); notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_message, parent, false)
        return VH(v)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val m = items[position]
        holder.from.text = m.from
        holder.subject.text = m.subject
        holder.date.text = m.date
        holder.itemView.setOnClickListener { onClick(m) }
    }

    override fun getItemCount(): Int = items.size

    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val from: TextView = v.findViewById(R.id.from)
        val date: TextView = v.findViewById(R.id.date)
        val subject: TextView = v.findViewById(R.id.subject)
    }
}
