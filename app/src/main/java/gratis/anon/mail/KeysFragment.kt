package gratis.anon.mail

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.RadioButton
import android.widget.TextView
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

class KeysFragment : Fragment() {

    private lateinit var keysEmpty: TextView
    private lateinit var contactsEmpty: TextView
    private lateinit var recyclerKeys: RecyclerView
    private lateinit var recyclerContacts: RecyclerView
    private lateinit var pubKeyInput: EditText
    private lateinit var btnDeleteSecret: Button

    private val keyAdapter = SecretKeyAdapter(::onKeyClick)
    private val contactAdapter = ContactAdapter(::onDeleteContact)

    private lateinit var importSecretLauncher: ActivityResultLauncher<Intent>
    private lateinit var importContactLauncher: ActivityResultLauncher<Intent>

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        importSecretLauncher = registerForActivityResult(
            ActivityResultContracts.StartActivityForResult()
        ) { res ->
            if (res.resultCode != Activity.RESULT_OK) return@registerForActivityResult
            res.data?.data?.let { importSecretKey(it) }
        }
        importContactLauncher = registerForActivityResult(
            ActivityResultContracts.StartActivityForResult()
        ) { res ->
            if (res.resultCode != Activity.RESULT_OK) return@registerForActivityResult
            res.data?.data?.let { importContact(it) }
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, saved: Bundle?
    ): View = inflater.inflate(R.layout.fragment_keys, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        keysEmpty = view.findViewById(R.id.keysEmpty)
        contactsEmpty = view.findViewById(R.id.contactsEmpty)
        recyclerKeys = view.findViewById(R.id.recyclerKeys)
        recyclerContacts = view.findViewById(R.id.recyclerContacts)
        pubKeyInput = view.findViewById(R.id.pubKeyInput)
        btnDeleteSecret = view.findViewById(R.id.btnDeleteSecret)

        recyclerKeys.layoutManager = LinearLayoutManager(requireContext())
        recyclerKeys.adapter = keyAdapter
        recyclerContacts.layoutManager = LinearLayoutManager(requireContext())
        recyclerContacts.adapter = contactAdapter

        view.findViewById<Button>(R.id.btnImportSecret).setOnClickListener {
            importSecretLauncher.launch(openFileIntent())
        }
        btnDeleteSecret.setOnClickListener { onDeleteActive() }
        view.findViewById<Button>(R.id.btnImportContactPaste).setOnClickListener { onImportPaste() }
        view.findViewById<Button>(R.id.btnImportContactFile).setOnClickListener {
            importContactLauncher.launch(openFileIntent())
        }

        refresh()
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        val keys = vault().list()
        val active = vault().getActiveFingerprint()
        keyAdapter.submit(keys, active)
        keysEmpty.visibility = if (keys.isEmpty()) View.VISIBLE else View.GONE
        recyclerKeys.visibility = if (keys.isEmpty()) View.GONE else View.VISIBLE
        btnDeleteSecret.isEnabled = keys.isNotEmpty()

        val contacts = roster().list()
        contactAdapter.submit(contacts)
        contactsEmpty.visibility = if (contacts.isEmpty()) View.VISIBLE else View.GONE
        recyclerContacts.visibility = if (contacts.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun openFileIntent(): Intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
        addCategory(Intent.CATEGORY_OPENABLE)
        type = "*/*"
    }

    private fun importSecretKey(uri: Uri) {
        try {
            val bytes = requireContext().contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: return run { status("ERROR: could not read file") }
            val entry = vault().add(bytes)
            vault().setActiveFingerprint(entry.fingerprint)
            Session.activeRing = entry.ring
            refresh()
            status("> imported '${entry.displayName}' (${entry.prettyFingerprint})")
        } catch (t: Throwable) {
            status("ERROR: not a valid secret key — ${t.message}")
        }
    }

    private fun importContact(uri: Uri) {
        try {
            val bytes = requireContext().contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: return run { status("ERROR: could not read file") }
            val c = roster().import(bytes)
            refresh()
            status("> imported contact '${c.displayName}' (${c.prettyFingerprint})")
        } catch (t: Throwable) {
            status("ERROR: not a valid public key — ${t.message}")
        }
    }

    private fun onImportPaste() {
        val txt = pubKeyInput.text.toString().trim()
        if (txt.isEmpty()) return UiUtils.toast(requireContext(), "paste a public key first")
        try {
            val c = roster().import(txt.toByteArray())
            pubKeyInput.text.clear()
            refresh()
            status("> imported contact '${c.displayName}' (${c.prettyFingerprint})")
        } catch (t: Throwable) {
            status("ERROR: not a valid public key — ${t.message}")
        }
    }

    private fun onKeyClick(entry: KeyVault.Entry) {
        vault().setActiveFingerprint(entry.fingerprint)
        Session.activeRing = entry.ring
        refresh()
        status("> active: ${entry.displayName}")
    }

    private fun onDeleteContact(c: ContactRoster.Contact) {
        AlertDialog.Builder(requireContext())
            .setTitle("Delete contact?")
            .setMessage(c.displayName)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.delete) { _, _ ->
                roster().delete(c.fingerprint)
                refresh()
                status("> deleted ${c.displayName}")
            }
            .show()
    }

    private fun onDeleteActive() {
        val active = vault().getActive() ?: return
        AlertDialog.Builder(requireContext())
            .setTitle("Delete '${active.displayName}'?")
            .setMessage("This removes the key from this device. Anything encrypted to its public key becomes undecryptable unless you have a backup.")
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.delete) { _, _ ->
                vault().delete(active.fingerprint)
                Session.clearPassphrase(active.fingerprint)
                Session.activeRing = vault().getActive()?.ring
                refresh()
                status("> deleted '${active.displayName}'")
            }
            .show()
    }

    private fun vault() = (requireActivity() as MainActivity).vault
    private fun roster() = (requireActivity() as MainActivity).roster
    private fun status(msg: String) = (requireActivity() as MainActivity).setStatus(msg)
}

private class SecretKeyAdapter(
    private val onClick: (KeyVault.Entry) -> Unit
) : RecyclerView.Adapter<SecretKeyAdapter.VH>() {

    private val items = mutableListOf<KeyVault.Entry>()
    private var activeFp: String? = null

    fun submit(list: List<KeyVault.Entry>, active: String?) {
        items.clear(); items.addAll(list); activeFp = active; notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_secret_key, parent, false)
        return VH(v)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val e = items[position]
        holder.name.text = e.displayName
        holder.fp.text = e.prettyFingerprint
        holder.radio.isChecked = (e.fingerprint == activeFp)
        holder.itemView.setOnClickListener { onClick(e) }
    }

    override fun getItemCount(): Int = items.size

    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val radio: RadioButton = v.findViewById(R.id.active)
        val name: TextView = v.findViewById(R.id.name)
        val fp: TextView = v.findViewById(R.id.fp)
    }
}

private class ContactAdapter(
    private val onDelete: (ContactRoster.Contact) -> Unit
) : RecyclerView.Adapter<ContactAdapter.VH>() {

    private val items = mutableListOf<ContactRoster.Contact>()

    fun submit(list: List<ContactRoster.Contact>) {
        items.clear(); items.addAll(list); notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_contact, parent, false)
        return VH(v)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val c = items[position]
        holder.name.text = c.displayName
        holder.fp.text = c.prettyFingerprint
        holder.delete.setOnClickListener { onDelete(c) }
    }

    override fun getItemCount(): Int = items.size

    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val name: TextView = v.findViewById(R.id.contactName)
        val fp: TextView = v.findViewById(R.id.contactFp)
        val delete: Button = v.findViewById(R.id.contactDelete)
    }
}
