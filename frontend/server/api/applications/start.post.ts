import { randomBytes } from 'node:crypto'
import { getTemporalClient, TASK_QUEUE, WORKFLOW_TYPE } from '../../utils/temporal'

export default defineEventHandler(async () => {
  const client = await getTemporalClient()
  const applicationId = randomBytes(4).toString('hex')
  const workflowId = `account-application-${applicationId}`

  // Temporal UI enrichment: the summary shows in the workflow list view,
  // the details are rendered as Markdown on the workflow page.
  const staticDetails = [
    `- **Application ID** — \`${applicationId}\``,
    '- Multi-step account opening form for NovaBank',
    '- All form state lives in this workflow — there is no database',
  ].join('\n')

  await client.workflow.start(WORKFLOW_TYPE, {
    taskQueue: TASK_QUEUE,
    workflowId,
    args: [applicationId],
    staticSummary: `NovaBank account application ${applicationId}`,
    staticDetails,
  })

  return { applicationId }
})
