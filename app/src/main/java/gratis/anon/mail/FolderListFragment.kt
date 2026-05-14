package gratis.anon.mail

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class FolderListFragment : Fragment() {

    private val scope = CoroutineScope(Dispatchers.Main)
    private lateinit var recycler: RecyclerView
    private lateinit var empty: TextView
    private lateinit var loadingContainer: View
    private lateinit var btnRefresh: Button
    private lateinit var activeAccountEmail: TextView
    private val adapter = FolderAdapter(::onFolderClick)

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, saved: Bundle?
    ): View = inflater.inflate(R.layout.fragment_folder_list, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        recycler = view.findViewById(R.id.recycler)
        empty = view.findViewById(R.id.empty)
        loadingContainer = view.findViewById(R.id.loadingContainer)
        btnRefresh = view.findViewById(R.id.btnRefresh)
        activeAccountEmail = view.findViewById(R.id.activeAccountEmail)

        recycler.layoutManager = LinearLayoutManager(requireContext())
        recycler.adapter = adapter

        btnRefresh.setOnClickListener { refresh() }
        view.findViewById<Button>(R.id.btnCompose).setOnClickListener {
            (requireActivity() as MainActivity).pushFragment(ComposeFragment())
        }
        view.findViewById<Button>(R.id.btnKeys).setOnClickListener {
            (requireActivity() as MainActivity).pushFragment(KeysFragment())
        }
        view.findViewById<Button>(R.id.btnSecurity).setOnClickListener {
            (requireActivity() as MainActivity).pushFragment(SecurityFragment())
        }
        view.findViewById<Button>(R.id.btnSignOut).setOnClickListener { onRemoveActive() }
        view.findViewById<Button>(R.id.btnSwitchAccount).setOnClickListener { showAccountSwitcher() }

        renderActiveAccount()
        refresh()
    }

    override fun onResume() {
        super.onResume()
        renderActiveAccount()
    }

    private fun renderActiveAccount() {
        val a = store().load()
        activeAccountEmail.text = a?.email ?: "—"
    }

    private fun refresh() {
        val account = store().load() ?: return
        status("connecting…")
        btnRefresh.isEnabled = false
        loadingContainer.visibility = View.VISIBLE
        empty.visibility = View.GONE
        recycler.visibility = View.GONE
        scope.launch {
            try {
                val folders = withContext(Dispatchers.IO) {
                    MailClient(account).listFolders()
                }
                adapter.submit(folders)
                loadingContainer.visibility = View.GONE
                empty.visibility = if (folders.isEmpty()) View.VISIBLE else View.GONE
                recycler.visibility = if (folders.isEmpty()) View.GONE else View.VISIBLE
                status("> ${folders.size} folder(s)")
            } catch (t: Throwable) {
                loadingContainer.visibility = View.GONE
                status("ERROR: ${t.message}")
            } finally {
                btnRefresh.isEnabled = true
            }
        }
    }

    private fun showAccountSwitcher() {
        val accounts = store().list()
        val activeEmail = store().load()?.email
        val labels = accounts.map { it.email }.toMutableList()
        labels.add("+ ADD ACCOUNT")
        val activeIdx = accounts.indexOfFirst { it.email == activeEmail }.coerceAtLeast(0)

        AlertDialog.Builder(requireContext())
            .setTitle("// MAILBOXES")
            .setSingleChoiceItems(labels.toTypedArray(), activeIdx) { dlg, which ->
                dlg.dismiss()
                if (which == accounts.size) {
                    // "+ ADD ACCOUNT" — open the setup screen.
                    (requireActivity() as MainActivity).pushFragment(AccountSetupFragment())
                } else {
                    val chosen = accounts[which]
                    if (chosen.email != activeEmail) {
                        store().setActive(chosen.email)
                        renderActiveAccount()
                        status("> switched to ${chosen.email}")
                        refresh()
                    }
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun onRemoveActive() {
        val active = store().load() ?: return
        AlertDialog.Builder(requireContext())
            .setTitle("Remove this mailbox?")
            .setMessage(
                "This wipes the saved credentials for ${active.email} from this device. " +
                "Other mailboxes (and the inbox on the server) are unaffected."
            )
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton("REMOVE") { _, _ ->
                store().remove(active.email)
                val next = store().load()
                if (next == null) {
                    (requireActivity() as MainActivity).replaceFragment(AccountSetupFragment())
                } else {
                    renderActiveAccount()
                    status("> removed ${active.email} · now on ${next.email}")
                    refresh()
                }
            }
            .show()
    }

    private fun onFolderClick(folder: MailClient.FolderInfo) {
        (requireActivity() as MainActivity).pushFragment(
            MessageListFragment.newInstance(folder.name)
        )
    }

    private fun store() = (requireActivity() as MainActivity).accountStore
    private fun status(msg: String) = (requireActivity() as MainActivity).setStatus(msg)
}

private class FolderAdapter(
    private val onClick: (MailClient.FolderInfo) -> Unit
) : RecyclerView.Adapter<FolderAdapter.VH>() {

    private val items = mutableListOf<MailClient.FolderInfo>()

    fun submit(list: List<MailClient.FolderInfo>) {
        items.clear(); items.addAll(list); notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_folder, parent, false)
        return VH(v)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val f = items[position]
        holder.name.text = f.name
        holder.count.text = if (f.unread > 0) "${f.unread}/${f.total}" else "${f.total}"
        holder.itemView.setOnClickListener { onClick(f) }
    }

    override fun getItemCount(): Int = items.size

    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val name: TextView = v.findViewById(R.id.folderName)
        val count: TextView = v.findViewById(R.id.folderCount)
    }
}
