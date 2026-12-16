package com.skydive.agent

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.skydive.agent.core.ActionProposal
import com.skydive.agent.core.ApprovalStatus
import com.skydive.agent.core.ProposalStep

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    SkydiveHome()
                }
            }
        }
    }
}

@Composable
private fun SkydiveHome() {
    var request by remember { mutableStateOf("") }
    var proposal by remember { mutableStateOf<ActionProposal?>(null) }
    var status by remember { mutableStateOf("Ready · local model not installed") }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        Text("SKYDIVE", style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
        Text("Your phone, with a co-pilot.", style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold)
        Text("Describe a task. Skydive will prepare a plan for your review. Nothing is executed in this foundation build.",
            style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)

        Card {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("ASSISTANT", style = MaterialTheme.typography.labelMedium)
                TextField(
                    value = request,
                    onValueChange = { request = it },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("What would you like help with?") },
                    minLines = 3
                )
                Button(
                    onClick = {
                        if (request.isNotBlank()) {
                            proposal = ActionProposal(
                                title = "Review your request",
                                userRequest = request.trim(),
                                steps = listOf(
                                    ProposalStep("Understand the task", "Interpret the request on this device"),
                                    ProposalStep("Prepare a safe plan", "Identify supported steps and risks"),
                                    ProposalStep("Ask for approval", "Show exact actions before anything happens")
                                ),
                                status = ApprovalStatus.PENDING
                            )
                            status = "Plan prepared · awaiting review"
                        }
                    },
                    enabled = request.isNotBlank(),
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Prepare a plan") }
            }
        }

        proposal?.let { current ->
            Card {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(current.title, style = MaterialTheme.typography.titleLarge)
                    Text(current.userRequest, style = MaterialTheme.typography.bodyMedium)
                    current.steps.forEachIndexed { index, step ->
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("${index + 1}.", fontWeight = FontWeight.Bold)
                            Column {
                                Text(step.title, fontWeight = FontWeight.SemiBold)
                                Text(step.description, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                    Text("Demo only: approval does not execute phone actions.",
                        color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = {
                            proposal = null
                            status = "Plan dismissed"
                        }) { Text("Dismiss") }
                        Button(onClick = {
                            status = "Execution is not available in this build"
                        }) { Text("Approve plan") }
                    }
                }
            }
        }

        Spacer(Modifier.height(4.dp))
        Text("DEVICE STATUS", style = MaterialTheme.typography.labelMedium)
        Text(status, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text("Local-first by design · Assisted control · You stay in charge",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
