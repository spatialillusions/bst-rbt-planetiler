export function assertCandidateStatus(manifest) {
  if (!manifest || manifest.status !== 'partial-development' || manifest.processingFailures !== 0) {
    throw new Error('Candidate is not a successful development build; inspect its build manifest before comparison');
  }
  return { status:manifest.status, processingFailures:manifest.processingFailures, profileArtifactSha256:manifest.profileArtifactSha256??null };
}
